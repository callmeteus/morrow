/*
 * gti.dev: ranks swipe candidates with the previous words of the sentence.
 */
package com.android.inputmethod.latin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Adds a bonus to candidates that often follow the previous word, so "não está" wins over "não
 * esta", and follows the language of the sentence. Pure Java, so it can be tested without a device.
 */
public final class SwipeRescorer {
    /**
     * Previous word used in the pair list for the first word of a sentence.
     */
    public static final String SENTENCE_START = "<s>";

    /**
     * The pair list stores bonuses in hundredths of a nat.
     */
    private static final float BONUS_SCALE = 0.01f;

    private final Map<String, Float> mBonuses = new HashMap<>();
    private final SwipeLanguage mLanguage;

    /**
     * Creates a rescorer without word pairs. Add them with {@link #load}.
     *
     * @param language Language of every known word
     */
    SwipeRescorer(final SwipeLanguage language) {
        mLanguage = language;
    }

    /**
     * Reads "previous TAB word TAB bonus" lines. Malformed lines are skipped.
     *
     * @param source Open reader over the pair list; the caller closes it
     * @return Number of pairs read
     * @throws IOException When the source cannot be read
     */
    public int load(final Reader source) throws IOException {
        final BufferedReader reader = new BufferedReader(source);
        String line;
        while ((line = reader.readLine()) != null) {
            final String[] parts = line.split("\t");
            if (parts.length != 3) continue;
            try {
                mBonuses.put(key(parts[0], parts[1]),
                        Integer.parseInt(parts[2].trim()) * BONUS_SCALE);
            } catch (NumberFormatException e) {
                // A damaged line only loses one pair.
            }
        }
        return mBonuses.size();
    }

    /**
     * Sorts candidates by decoder score plus the pair and language bonuses, best first.
     *
     * @param previousWords Words before the swipe, nearest first. {@link #SENTENCE_START} marks the
     *         start of the sentence; empty when unknown
     * @param englishKeyboard True when the active keyboard language is English
     * @param words Candidates from the decoder
     * @param scores Decoder score of each candidate, higher is better
     * @param limit Most candidates to return
     * @return The best candidates in their new order
     */
    public String[] rank(final String[] previousWords, final boolean englishKeyboard,
            final String[] words, final float[] scores, final int limit) {
        final String previousWord = previousWords.length == 0 ? null : previousWords[0];
        final double english = mLanguage.chanceOfEnglish(previousWords, englishKeyboard);
        final int count = Math.min(words.length, scores.length);
        final String[] sorted = new String[count];
        final float[] totals = new float[count];
        for (int i = 0; i < count; ++i) {
            final float total = scores[i] + bonus(previousWord, words[i])
                    + mLanguage.bonus(words[i], english);
            int at = i;
            while (at > 0 && totals[at - 1] < total) {
                totals[at] = totals[at - 1];
                sorted[at] = sorted[at - 1];
                --at;
            }
            totals[at] = total;
            sorted[at] = words[i];
        }
        final String[] best = new String[Math.min(limit, count)];
        System.arraycopy(sorted, 0, best, 0, best.length);
        return best;
    }

    private float bonus(final String previousWord, final String word) {
        if (previousWord == null || previousWord.isEmpty()) return 0f;
        final Float value = mBonuses.get(key(previousWord, word));
        return value == null ? 0f : value;
    }

    private static String key(final String previousWord, final String word) {
        return previousWord.toLowerCase(Locale.ROOT) + '\t' + word.toLowerCase(Locale.ROOT);
    }
}
