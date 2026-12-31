package dev.gti.gboard;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/**
 * Thin Java wrapper around the vendored TinyASR engine (loaded as libtinyasr_jni.so).
 *
 * The bundled model recognizes English, Spanish, Italian and Portuguese.
 * Nothing here touches the network or Google's speech service.
 */
public final class VoiceEngine {
    private static final String TAG = "VoiceEngine";
    private static final String MODEL_ASSET = "tinyasr_model.bin";
    private static final String VAD_ASSET = "silero_vad.bin";
    // Versioned folder, so a model change forces a new copy from the assets.
    private static final String MODEL_DIR = "tinyasr-en-es-it-pt-v1";

    private static long ctx = 0;

    static {
        System.loadLibrary("tinyasr_jni");
    }

    private VoiceEngine() {}

    // --- JNI (implemented in packages/ai-model/tinyasr-jni/tinyasr_jni.cpp) ---
    private static native long nativeInit(String modelPath, String vadPath);
    private static native void nativeFree(long ctx);
    private static native String nativeTranscribe(long ctx, float[] audio, String language);

    public static boolean isReady() { return ctx != 0; }

    /**
     * Copy a bundled model out of assets into internal storage (first run only).
     * The copy goes to a temporary name first, so an interrupted one is never
     * taken for the model.
     */
    private static String ensureModel(Context context, String asset) throws IOException {
        File dir = new File(context.getFilesDir(), MODEL_DIR);
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("cannot create models dir");
        File out = new File(dir, asset);
        if (out.exists()) return out.getAbsolutePath();
        File part = new File(dir, asset + ".part");
        try (InputStream in = context.getAssets().open(asset);
             FileOutputStream fo = new FileOutputStream(part)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
        }
        if (!part.renameTo(out)) throw new IOException("could not rename " + part);
        Log.i(TAG, "Model extracted: " + out + " (" + out.length() + " bytes)");
        return out.getAbsolutePath();
    }

    /** Load the model into the engine. Must be called once, off the UI thread. */
    public static synchronized void init(Context context) throws IOException {
        if (ctx != 0) return;
        String model = ensureModel(context, MODEL_ASSET);
        long c = nativeInit(model, ensureModel(context, VAD_ASSET));
        if (c == 0) throw new IOException("could not load " + model);
        ctx = c;
        Log.i(TAG, "VoiceEngine ready");
    }

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "voice-transcribe");
        t.setPriority(Thread.NORM_PRIORITY);
        return t;
    });

    /**
     * Transcribe 16 kHz mono float audio. Must only be called from the single
     * transcribe executor (the engine runs one transcription at a time).
     */
    public static String transcribe(float[] audio, String language) {
        if (ctx == 0 || audio == null || audio.length == 0) return "";
        return nativeTranscribe(ctx, audio, language);
    }

    public static ExecutorService executor() { return EXEC; }

    public static synchronized void release() {
        if (ctx != 0) {
            nativeFree(ctx);
            ctx = 0;
        }
    }
}
