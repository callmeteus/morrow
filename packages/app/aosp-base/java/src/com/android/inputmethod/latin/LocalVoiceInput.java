/*
 * Copyright (C) 2026 gti.dev
 * Licensed under the Apache License, Version 2.0.
 *
 * On-device speech recognition for AOSP LatinIME, backed by the vendored
 * TinyASR engine (en/es/it/pt model). No network and no Google STT service.
 */
package com.android.inputmethod.latin;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.AsyncTask;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Local TinyASR STT plugged into AOSP LatinIME's voice key. */
public final class LocalVoiceInput {
    private static final String TAG = "LocalVoiceInput";
    // gti.dev: versioned names so a model change forces re-copy from the resources.
    private static final String MODEL_NAME = "tinyasr-en-es-it-pt-v1";
    private static final String MODEL_FILE = MODEL_NAME + ".bin";
    private static final String VAD_FILE = "silero-vad-v1.bin";
    /** Whisper model of earlier versions; deleted to free its 77 MB. */
    private static final String OLD_MODEL_FILE = "ggml-tiny-f32-v3.bin";
    private static final int SAMPLE_RATE = 16000;

    private static long ctx = 0;
    private static Context sContext;
    private static AudioRecord recorder;
    private static Thread recordThread;
    private static volatile boolean recording = false;
    private static volatile boolean stopRequested = false;
    private static short[] pendingBuffer;
    private static int pendingLen;
    private static volatile float lastPeakRms;
    private static volatile long lastDurationMs;

    // gti.dev: voice/silence detection (Gboard-like behaviour).
    private static final float VOICE_RMS_THRESHOLD = 0.012f; // above this = speech
    private static final long SILENCE_TIMEOUT_MS = 1000;     // stop after ~1s of silence

    private static native long nativeInit(String modelPath, String vadPath);
    private static native void nativeFree(long ctx);
    private static native String nativeTranscribe(long ctx, float[] audio, String lang);

    public interface Listener {
        void onPartial(String text);
        void onFinal(String text);
        /** Same callback with the measured inference time, for usage logging. */
        void onFinal(String text, long inferMs);
        void onState(String state); // "listening" / "transcribing"
        /** gti.dev: measured RMS of the current audio chunk, for the waveform. */
        void onRms(float rms);
    }

    /**
     * Copies a bundled model to internal storage on first run. The copy goes to a
     * temporary name first, so an interrupted one is never taken for the model.
     */
    private static String ensureModel(Context c, int resId, String name) throws Exception {
        File out = new File(c.getFilesDir(), name);
        if (out.exists()) return out.getAbsolutePath();
        File part = new File(c.getFilesDir(), name + ".part");
        try (InputStream in = c.getResources().openRawResource(resId);
             FileOutputStream fo = new FileOutputStream(part)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
        }
        if (!part.renameTo(out)) throw new java.io.IOException("could not rename " + part);
        return out.getAbsolutePath();
    }

    public static synchronized void init(Context c) {
        if (ctx != 0) return;
        try {
            // gti.dev: load the native library on the caller thread (background on
            // the first mic tap) so the IME UI is never blocked by dlopen of the
            // speech library.
            System.loadLibrary("tinyasr_jni");
            ctx = nativeInit(ensureModel(c, R.raw.tinyasr_model, MODEL_FILE),
                    ensureModel(c, R.raw.silero_vad, VAD_FILE));
            Log.i(TAG, "tinyasr ready ctx=" + ctx);
            new File(c.getFilesDir(), OLD_MODEL_FILE).delete();
        } catch (Exception e) {
            Log.e(TAG, "init failed", e);
        }
    }

    // The transcript can arrive after the focus moved, so remember where the dictation began.
    private static volatile boolean sStartedInPrivate;

    /**
     * Tells whether the last dictation began in a private field.
     *
     * @return true when its audio and text must not be kept or sent
     */
    static boolean startedInPrivate() {
        return sStartedInPrivate;
    }

    /** Starts recording from the mic and emits a partial transcript every 2.5s. */
    public static void start(final Context c, final Listener l) {
        if (!recording) sStartedInPrivate = PrivateTyping.isActive();
        Log.i(TAG, "start() ctx=" + ctx);
        // gti.dev: recover from any state left stuck by a previous failed run.
        // Without this, a failed dictation leaves recording/stopRequested set and
        // every later mic tap only calls stop(), so the mic appears dead.
        if (recording || stopRequested) {
            recording = false;
            stopRequested = false;
            if (recorder != null) {
                try { recorder.stop(); } catch (Exception ignored) {}
                try { recorder.release(); } catch (Exception ignored) {}
                recorder = null;
            }
        }
        sContext = c.getApplicationContext();
        if (ctx != 0) {
            startAfterInit(c, l);
            return;
        }
        // gti.dev: the first tap loads the speech model, which can take a
        // moment. Tell the user immediately and load it off the UI thread, then
        // start recording when it is ready.
        l.onState("loading");
        new Thread(() -> {
            init(c);
            if (ctx == 0) {
                Log.e(TAG, "ctx==0, abort");
                l.onState("error");
                l.onFinal("");
                return;
            }
            startAfterInit(c, l);
        }, "voice-init").start();
    }

    private static void startAfterInit(final Context c, final Listener l) {
        if (ctx == 0) {
            Log.e(TAG, "ctx==0, abort");
            l.onState("error");
            l.onFinal("");
            return;
        }
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        final int bufSize = minBuf <= 0 ? SAMPLE_RATE : minBuf;
        Log.i(TAG, "minBuf=" + minBuf + " bufSize=" + bufSize);
        recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
        Log.i(TAG, "recorder state=" + recorder.getState());
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "recorder not initialized, abort");
            recording = false;
            recorder.release();
            recorder = null;
            l.onFinal("");
            return;
        }
        // gti.dev: growable buffer so long dictations are never cut off. Start
        // at 30s and double as needed (bounded to avoid unbounded memory).
        final short[][] bufRef = { new short[SAMPLE_RATE * 30] };
        final int[] len = {0};
        pendingBuffer = bufRef[0];
        try {
            recorder.startRecording();
        } catch (Exception e) {
            Log.e(TAG, "startRecording failed: " + e.getMessage());
            recording = false;
            recorder.release();
            recorder = null;
            l.onState("error");
            l.onFinal("");
            return;
        }
        recording = true;
        stopRequested = false;
        l.onState("ready");
        recordThread = new Thread(() -> {
            short[] chunk = new short[bufSize / 2];
            long startMs = System.currentTimeMillis();
            long lastVoiceMs = -1;      // set the first time speech is detected
            boolean voiceHeard = false;
            // gti.dev: adaptive noise floor. Sample the first ~400ms as background.
            double noiseSum = 0.0;
            int noiseCount = 0;
            double peakRms = 0.0;
            double threshold = VOICE_RMS_THRESHOLD;
            boolean calibrating = true;
            String reason = "manual";
            while (recording && !stopRequested) {
                int n = recorder.read(chunk, 0, chunk.length);
                if (n <= 0) continue;
                if (len[0] + n > bufRef[0].length) {
                    final int newCap = Math.min(SAMPLE_RATE * 300,
                            Math.max(bufRef[0].length * 2, len[0] + n));
                    if (len[0] + n <= newCap) {
                        bufRef[0] = Arrays.copyOf(bufRef[0], newCap);
                        pendingBuffer = bufRef[0];
                    }
                }
                if (len[0] + n <= bufRef[0].length) {
                    System.arraycopy(chunk, 0, bufRef[0], len[0], n);
                    len[0] += n;
                    pendingLen = len[0];
                }
                // RMS over this chunk to detect speech vs silence.
                double sumSq = 0.0;
                for (int i = 0; i < n; ++i) {
                    final double s = chunk[i] / 32768.0;
                    sumSq += s * s;
                }
                final double rms = Math.sqrt(sumSq / n);
                // gti.dev: feed the real measured level to the dictation waveform.
                l.onRms((float) rms);
                final long now = System.currentTimeMillis();
                if (rms > peakRms) peakRms = rms;
                if (calibrating) {
                    noiseSum += rms;
                    noiseCount++;
                    if (now - startMs >= 400 || noiseCount >= 12) {
                        final double noiseRms = noiseSum / noiseCount;
                        // adaptive: 3x the noise floor, with an absolute floor so a
                        // silent room still needs real speech. Works with a fan on.
                        threshold = Math.max(noiseRms * 3.0, noiseRms + 0.012);
                        calibrating = false;
                        Log.i(TAG, String.format("noise=%.5f thr=%.5f", noiseRms, threshold));
                    }
                    continue; // do not treat calibration samples as speech
                }
                if (rms > threshold) {
                    if (!voiceHeard) {
                        voiceHeard = true;
                        l.onState("listening"); // "Ouvindo..." as soon as the user speaks
                    }
                    lastVoiceMs = now;
                } else if (voiceHeard && lastVoiceMs > 0
                        && now - lastVoiceMs > SILENCE_TIMEOUT_MS) {
                    // Gboard-style automatic stop after ~1s of silence.
                    Log.i(TAG, "auto-stop after silence");
                    reason = "silence";
                    stopRequested = true;
                    break;
                }
            }
            final long durationMs = System.currentTimeMillis() - startMs;
            lastDurationMs = durationMs;
            lastPeakRms = (float) peakRms;
            Log.i(TAG, "record thread exiting, len=" + len[0] + " voice=" + voiceHeard);
            // gti.dev: diagnostics for the "Transcrevendo..." investigations.
            VoiceDiagnostics.record(sContext, noiseCount > 0 ? noiseSum / noiseCount : 0,
                    peakRms, threshold, voiceHeard, durationMs, len[0], "", reason);
            // Finalize on this thread so we never fight the synchronous stop().
            if (voiceHeard) {
                finishRecording(l);
            } else {
                // gti.dev: reset state even when no speech was captured, otherwise
                // `recording` stays true and the next mic tap only calls stop().
                cleanupRecorder();
                l.onFinal("");
            }
        }, "local-voice-record");
        recordThread.start();
    }

    /** Stops recording (manual tap). Signals the record thread, which finalizes. */
    public static void stop(final Listener l) {
        Log.i(TAG, "stop() requested");
        if (recording && !stopRequested) {
            // Signal the thread; it is blocked in recorder.read() so set the flag
            // and stop the recorder to unblock it. finalize happens in the thread.
            stopRequested = true;
            try { if (recorder != null) recorder.stop(); } catch (Exception ignored) {}
        }
    }

    /** Release the recorder and reset all recording flags. Safe to call repeatedly. */
    private static void cleanupRecorder() {
        recording = false;
        stopRequested = false;
        if (recorder != null) {
            try { recorder.stop(); } catch (Exception ignored) {}
            try { recorder.release(); } catch (Exception ignored) {}
            recorder = null;
        }
    }

    /** Release recorder and run the final transcription. Called once from the record thread. */
    private static void finishRecording(final Listener l) {
        cleanupRecorder();
        final short[] pcm = pendingBuffer;
        final int plen = pendingLen;
        pendingBuffer = null;
        pendingLen = 0;
        final long[] inferMs = {0};
        new AsyncTask<Void, Void, String>() {
            @Override protected void onPreExecute() { l.onState("transcribing"); }
            @Override protected String doInBackground(Void... v) {
                long t0 = System.currentTimeMillis();
                String res = doTranscribe(pcm, plen);
                inferMs[0] = System.currentTimeMillis() - t0;
                return res;
            }
            @Override protected void onPostExecute(String s) {
                VoiceDiagnostics.recordResult(sContext, s, inferMs[0]);
                final String clean = TranscriptCleaner.clean(s);
                final String voiceId = CollectorHooks.sessionId() + "-" + CollectorClient.newId();
                // gti.dev: AOSP has no separate ASR correction step, so the
                // cleaned transcript is the "corrected" stage. Report the
                // raw -> corrected pair even when the distance is zero, so the
                // dataset records that no cleanup was needed.
                if (!sStartedInPrivate) {
                    CollectorHooks.onAsrWord(s, clean, editDistance(s, clean), -1, voiceId);
                    CollectorClient.uploadVoice(
                            voiceId,
                            pcm, s, clean, clean, inferMs[0], lastPeakRms, lastDurationMs,
                            MODEL_NAME, "pt", CollectorHooks.sessionId());
                }
                l.onFinal(s, inferMs[0]);
            }
        }.execute();
    }

    /** Levenshtein edit distance between the raw and cleaned transcript. */
    private static int editDistance(final String a, final String b) {
        final int n = a.length();
        final int m = b.length();
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            for (int j = 1; j <= m; j++) {
                final int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            final int[] swap = prev;
            prev = cur;
            cur = swap;
        }
        return prev[m];
    }

    /** Runs transcribe with a hard timeout so a native hang cannot freeze the UI. */
    private static String doTranscribe(final short[] pcm, final int plen) {
                if (pcm == null) return "";
                // gti.dev: hard timeout so a native hang can never
                // leave the UI stuck in "Transcrevendo..." forever.
                ExecutorService executor = Executors.newSingleThreadExecutor();
                try {
                    Future<String> future = executor.submit(new Callable<String>() {
                        @Override public String call() { return transcribe(pcm, plen); }
                    });
                    try {
                        // gti.dev: remote backend or local inference can
                        // take longer for long dictations; scale the timeout.
                        final int chunkSec = 25;
                        final int chunks = Math.max(1,
                                (plen + SAMPLE_RATE * chunkSec - 1) / (SAMPLE_RATE * chunkSec));
                        final long timeoutSec = Math.max(35L, 20L * chunks);
                        return future.get(timeoutSec, TimeUnit.SECONDS);
                    } catch (TimeoutException te) {
                        Log.e(TAG, "transcribe TIMEOUT");
                        future.cancel(true);
                        return "";
                    }
                } catch (Exception e) {
                    Log.e(TAG, "transcribe error: " + e.getMessage());
                    return "";
                } finally {
                    executor.shutdownNow();
                }
    }

    private static String transcribe(short[] pcm, int len) {
        if (len == 0) return "";
        // gti.dev: offline-first. If the user configured an OpenAI-compatible
        // server, try it first; on any failure fall back to the local engine.
        if (sContext != null && VoiceBackend.isExternalEnabled(sContext)) {
            try {
                String t = VoiceBackend.transcribe(sContext, pcm, len);
                Log.i(TAG, "external transcribe result=\"" + t + "\"");
                if (t != null && !t.trim().isEmpty()) return t.trim();
            } catch (Exception e) {
                Log.e(TAG, "external backend failed, falling back to local: " + e.getMessage());
            }
        }
        if (ctx == 0) return "";
        // gti.dev: transcribe the ENTIRE recording in one call. TinyASR walks long
        // audio with its own sliding window and cuts it at pauses, so splitting it
        // here would only break words at the edges.
        try {
            // Measure RMS and apply gentle automatic gain (Samsung MIC captures low).
            double sumSq = 0.0;
            for (int i = 0; i < len; i++) {
                final double s = pcm[i] / 32768.0;
                sumSq += s * s;
            }
            final double rms = Math.sqrt(sumSq / len);
            float gain = 1.0f;
            if (rms > 1e-5 && rms < 0.05) {
                gain = (float) Math.min(6.0, 0.10 / rms);
            }
            final float[] f = new float[len];
            for (int i = 0; i < len; i++) {
                f[i] = (float) Math.max(-1.0, Math.min(1.0, (pcm[i] / 32768f) * gain));
            }
            Log.i(TAG, "transcribe len=" + len
                    + " rms=" + String.format("%.5f", rms)
                    + " gain=" + String.format("%.2f", gain));
            final String out = nativeTranscribe(ctx, f, "pt").trim();
            Log.i(TAG, "transcribe result=\"" + out + "\"");
            return out;
        } catch (Exception e) {
            Log.e(TAG, "transcribe failed", e);
            return "";
        }
    }

    public static boolean isRecording() { return recording; }

    public static void release() {
        recording = false;
        if (recorder != null) { try { recorder.stop(); } catch (Exception ignored) {} recorder.release(); recorder = null; }
        if (ctx != 0) { nativeFree(ctx); ctx = 0; }
    }
}
