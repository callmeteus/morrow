/*
 * gti.dev: Java facade for the OpenSwipe neural gesture decoder (MIT).
 * The model is copied from assets on first run; if the native library or model
 * is missing, isReady() returns false and the IME keeps the old behaviour.
 */
package com.android.inputmethod.latin;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Map;

/** Decodes a swipe trace into ranked words using the local neural model. */
public final class SwipeDecoder {
    private static final String TAG = "SwipeDecoder";
    private static final String MODEL_ASSET = "swipe_model.bin";
    private static final String MODEL_FILE = "swipe_model_v1.bin";

    static { System.loadLibrary("swipe"); }

    private static native boolean nativeCreate(String modelPath, String layoutPath);
    private static native void nativeSetLayout(int[] labels, float[] geom);

    private static final String LAYOUT_TSV =
        "letter\tcx\tcy\thalf_w\thalf_h\n"
        + "q\t0.05\t0.1667\t0.05\t0.1667\n"
        + "w\t0.15\t0.1667\t0.05\t0.1667\n"
        + "e\t0.25\t0.1667\t0.05\t0.1667\n"
        + "r\t0.35\t0.1667\t0.05\t0.1667\n"
        + "t\t0.45\t0.1667\t0.05\t0.1667\n"
        + "y\t0.55\t0.1667\t0.05\t0.1667\n"
        + "u\t0.65\t0.1667\t0.05\t0.1667\n"
        + "i\t0.75\t0.1667\t0.05\t0.1667\n"
        + "o\t0.85\t0.1667\t0.05\t0.1667\n"
        + "p\t0.95\t0.1667\t0.05\t0.1667\n"
        + "a\t0.10\t0.5\t0.05\t0.1667\n"
        + "s\t0.20\t0.5\t0.05\t0.1667\n"
        + "d\t0.30\t0.5\t0.05\t0.1667\n"
        + "f\t0.40\t0.5\t0.05\t0.1667\n"
        + "g\t0.50\t0.5\t0.05\t0.1667\n"
        + "h\t0.60\t0.5\t0.05\t0.1667\n"
        + "j\t0.70\t0.5\t0.05\t0.1667\n"
        + "k\t0.80\t0.5\t0.05\t0.1667\n"
        + "l\t0.90\t0.5\t0.05\t0.1667\n"
        + "z\t0.20\t0.8333\t0.05\t0.1667\n"
        + "x\t0.30\t0.8333\t0.05\t0.1667\n"
        + "c\t0.40\t0.8333\t0.05\t0.1667\n"
        + "v\t0.50\t0.8333\t0.05\t0.1667\n"
        + "b\t0.60\t0.8333\t0.05\t0.1667\n"
        + "n\t0.70\t0.8333\t0.05\t0.1667\n"
        + "m\t0.80\t0.8333\t0.05\t0.1667\n";
    private static native int nativeSetWords(String[] words, int[] freqs);
    private static native String[] nativeDecode(float[] xs, float[] ys, long[] ts,
            float aspect, float[] outScores);
    private static native boolean nativeReady();

    private static boolean sInitAttempted = false;

    private static Context sContext;

    /** gti.dev: records a decoded gesture for opt-in diagnostics. */
    public static void recordDiagnostics(int[] xs, int[] ys, long[] ts, String[] decoded) {
        if (sContext == null) return;
        SwipeDiagnostics.record(sContext, xs, ys, ts, decoded, sKeyboardWidth, sKeyboardHeight);
        CollectorHooks.onSwipe(xs, ys, ts, decoded, sKeyboardWidth, sKeyboardHeight,
                getCollectorGeometry(), getCollectorArea());
    }

    /** Copies the model from assets and initialises the native engine once. */
    public static synchronized boolean init(Context c) {
        sContext = c.getApplicationContext();
        if (sInitAttempted) return nativeReady();
        sInitAttempted = true;
        try {
            File out = new File(c.getFilesDir(), MODEL_FILE);
            // Always written again: an app update can bring a new model of the same size.
            try (InputStream in = c.getResources().openRawResource(R.raw.swipe_model);
                 FileOutputStream fo = new FileOutputStream(out)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            }
            File layout = new File(c.getFilesDir(), "swipe_layout.tsv");
            try (FileOutputStream lfo = new FileOutputStream(layout)) {
                lfo.write(LAYOUT_TSV.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            boolean ok = nativeCreate(out.getAbsolutePath(), layout.getAbsolutePath());
            Log.i(TAG, "init model=" + ok + " ready=" + nativeReady());
            return ok;
        } catch (Exception e) {
            Log.e(TAG, "init failed: " + e.getMessage());
            return false;
        }
    }

    private static int sKeyboardWidth = 1, sKeyboardHeight = 1;

    public static void setKeyboardSize(int width, int height) {
        if (width > 0 && height > 0) { sKeyboardWidth = width; sKeyboardHeight = height; }
    }

    /**
     * Feeds the REAL key geometry from the AOSP keyboard into the engine, so
     * swipe points and key centres share the same coordinate frame.
     */
    // gti.dev: the keyboard geometry rarely changes. Rebuilding and logging it
    // on every suggestion request adds latency to the typing path.
    private static com.android.inputmethod.keyboard.Keyboard sLastLayoutKeyboard;
    // gti.dev: real key geometry, normalized to the keyboard box. Passed to the
    // collector so a gesture can be stored in the letter-area coordinate frame
    // expected by the gesture trainer.
    private static float[] sCollectorGeometry;
    private static float[] sCollectorArea;
    // gti.dev: letter box of the current keyboard, null until a letter layout was shown.
    private static SwipeLetterArea sLetterArea;
    // gti.dev: candidates asked from the decoder before the previous word reorders them.
    private static final int RESCORE_CANDIDATES = 10;
    private static final int SHOWN_CANDIDATES = 3;
    private static SwipeRescorer sRescorer;

    public static float[] getCollectorGeometry() { return sCollectorGeometry; }
    public static float[] getCollectorArea() { return sCollectorArea; }

    public static void setLayoutFromKeyboard(com.android.inputmethod.keyboard.Keyboard keyboard) {
        if (!sInitAttempted || keyboard == null) return;
        if (keyboard == sLastLayoutKeyboard) return;
        sLastLayoutKeyboard = keyboard;
        final float w = keyboard.mId.mWidth;
        final float h = keyboard.mId.mHeight;
        if (w <= 0 || h <= 0) return;
        java.util.ArrayList<Integer> labels = new java.util.ArrayList<>();
        java.util.ArrayList<Float> geom = new java.util.ArrayList<>();
        float minx = 1f, maxx = 0f, miny = 1f, maxy = 0f;
        for (com.android.inputmethod.keyboard.Key key : keyboard.getSortedKeys()) {
            // Capital letters (start of a sentence) use the same keys.
            final int code = Character.toLowerCase(key.getCode());
            if (code < 'a' || code > 'z') continue;
            final float cx = (key.getX() + key.getWidth() / 2f) / w;
            final float cy = (key.getY() + key.getHeight() / 2f) / h;
            final float hw = (key.getWidth() / 2f) / w;
            final float hh = (key.getHeight() / 2f) / h;
            labels.add(code);
            geom.add(cx); geom.add(cy); geom.add(hw); geom.add(hh);
            minx = Math.min(minx, cx - hw); maxx = Math.max(maxx, cx + hw);
            miny = Math.min(miny, cy - hh); maxy = Math.max(maxy, cy + hh);
        }
        if (labels.isEmpty()) return;
        sCollectorGeometry = new float[geom.size()];
        for (int i = 0; i < sCollectorGeometry.length; i++) sCollectorGeometry[i] = geom.get(i);
        sCollectorArea = new float[] { minx, miny, maxx, maxy };
        int[] l = new int[labels.size()];
        for (int i = 0; i < l.length; i++) l[i] = labels.get(i);
        float[] g = new float[geom.size()];
        for (int i = 0; i < g.length; i++) g[i] = geom.get(i);
        // gti.dev: the decoder works in the letter area; the collector keeps the keyboard box.
        final SwipeLetterArea letters = new SwipeLetterArea(minx * w, miny * h, maxx * w, maxy * h);
        for (int i = 0; i + 3 < g.length; i += 4) {
            g[i] = letters.x(g[i] * w);
            g[i + 1] = letters.y(g[i + 1] * h);
            g[i + 2] = letters.width(g[i + 2] * w);
            g[i + 3] = letters.height(g[i + 3] * h);
        }
        sLetterArea = letters;
        nativeSetLayout(l, g);
    }

    public static boolean isReady() { return sInitAttempted && nativeReady(); }

    /**
     * Decodes gesture points given in keyboard pixel coordinates.
     *
     * @param xPx Horizontal positions
     * @param yPx Vertical positions
     * @param times Time of each point in milliseconds
     * @param count Number of valid points
     * @param previousWords Words before the swipe, nearest first, see {@link SwipeRescorer#rank}
     * @param englishKeyboard True when the active keyboard language is English
     * @return Best words first, empty when nothing can be decoded
     */
    public static String[] decodeGesture(int[] xPx, int[] yPx, long[] times, int count,
            String[] previousWords, boolean englishKeyboard) {
        final SwipeLetterArea letters = sLetterArea;
        if (!isReady() || letters == null || count < 2) return new String[0];
        final float[] xs = new float[count];
        final float[] ys = new float[count];
        final long[] ts = new long[count];
        for (int i = 0; i < count; ++i) {
            xs[i] = letters.x(xPx[i]);
            ys[i] = letters.y(yPx[i]);
            ts[i] = times[i];
        }
        final float aspect = letters.aspect();
        StringBuilder dbg = new StringBuilder("pts=");
        for (int i = 0; i < count; ++i) dbg.append(String.format("(%.2f,%.2f)", xs[i], ys[i]));
        Log.i(TAG, "decode n=" + count + " kb=" + sKeyboardWidth + "x" + sKeyboardHeight + " " + dbg);
        final float[] scores = new float[RESCORE_CANDIDATES];
        final String[] words = nativeDecode(xs, ys, ts, aspect, scores);
        final SwipeRescorer rescorer = sRescorer;
        if (rescorer == null) return java.util.Arrays.copyOf(words,
                Math.min(SHOWN_CANDIDATES, words.length));
        return rescorer.rank(previousWords, englishKeyboard, words, scores,
                SHOWN_CANDIDATES);
    }

    /**
     * Loads the bundled word, frequency and language lean list into the decoder lexicon.
     */
    public static synchronized int initWords(Context c) {
        Log.i(TAG, "initWords called, attempted=" + sInitAttempted);
        if (!sInitAttempted) return 0;
        try {
            java.util.ArrayList<String> words = new java.util.ArrayList<>();
            java.util.ArrayList<Integer> freqs = new java.util.ArrayList<>();
            java.util.ArrayList<Integer> leans = new java.util.ArrayList<>();
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(c.getResources().openRawResource(R.raw.swipe_words),
                            java.nio.charset.StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                words.add(line.substring(0, tab));
                final int second = line.indexOf('\t', tab + 1);
                final int end = second < 0 ? line.length() : second;
                try { freqs.add(Integer.parseInt(line.substring(tab + 1, end).trim())); }
                catch (Exception e) { freqs.add(128); }
                leans.add(second < 0 ? 0 : Integer.parseInt(line.substring(second + 1).trim()));
            }
            r.close();
            final java.util.List<VocabularyDictionary.Entry> vocabulary =
                    VocabularyDictionary.load(c);
            if (sRescorer == null) {
                final SwipeRescorer rescorer = new SwipeRescorer(
                        VocabularyDictionary.languageOf(vocabulary, words, leans));
                try (java.io.Reader pairs = new java.io.InputStreamReader(
                        c.getResources().openRawResource(R.raw.swipe_pairs),
                        java.nio.charset.StandardCharsets.UTF_8)) {
                    Log.i(TAG, "word pairs=" + rescorer.load(pairs));
                }
                sRescorer = rescorer;
            }
            VocabularyDictionary.mergeInto(vocabulary, words, freqs);
            // gti.dev: add the words the user typed repeatedly so the swipe
            // decoder recognises them as first-class entries, not just a score
            // boost on whatever the main dictionary returned.
            final UserLexicon lexicon = UserLexicon.get();
            SwipeUserWords.merge(words, freqs, SwipeUserWords.personalWords(c),
                    lexicon == null ? java.util.Collections.<String, Integer>emptyMap()
                            : lexicon.frequentWords(UserLexicon.FREQUENT_THRESHOLD));
            SwipeUserWords.observe(c, () -> reloadUserWords(c));
            int[] f = new int[freqs.size()];
            for (int i = 0; i < f.length; i++) f[i] = freqs.get(i);
            int n = setWords(words.toArray(new String[0]), f);
            Log.i(TAG, "initWords=" + n);
            return n;
        } catch (Exception e) {
            Log.e(TAG, "initWords failed: " + e.getMessage());
            return 0;
        }
    }

    /** Supplies the dictionary word list (word + 0..255 frequency). */
    public static int setWords(String[] words, int[] freqs) {
        return nativeSetWords(words, freqs);
    }

    /** gti.dev: reload the bundled words plus the freshly learned user words. */
    public static void reloadUserWords(final Context c) {
        if (isReady()) initWords(c);
    }
}
