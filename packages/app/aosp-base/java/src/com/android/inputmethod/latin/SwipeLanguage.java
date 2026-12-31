/*
 * gti.dev: tells which language the sentence is in, so swiping works in Portuguese and English.
 */
package com.android.inputmethod.latin;

import java.util.Arrays;
import java.util.Locale;

/**
 * Follows the language of the sentence. Every known word has a lean: how much more likely it is in
 * English than in Portuguese, in nats (negative means Portuguese). The words before the swipe give
 * the chance that the sentence is English, and each candidate gains or loses points with it.
 * Pure Java, so it can be tested without a device.
 */
final class SwipeLanguage {
    /**
     * Previous words that are looked at.
     */
    static final int CONTEXT_WORDS = 3;

    private static final float LEAN_SCALE = 0.01f;
    /**
     * Chance of English before any word is known, by the language of the keyboard.
     */
    private static final double PRIOR_ENGLISH_KEYBOARD = 0.7;
    private static final double PRIOR_OTHER_KEYBOARD = 0.4;
    /**
     * Most that one previous word can say about the language.
     */
    private static final double MAX_EVIDENCE = 4;
    /**
     * The other language always keeps this chance, because people mix both in one sentence.
     */
    private static final double MIN_CHANCE = 0.004;

    /**
     * One word per entry: hash in the high half, lean in the low half. Sorted once complete. A map
     * of 170 thousand strings would cost ten times the memory.
     */
    private long[] mLeans = new long[1024];
    private int mCount;

    /**
     * Adds a word. Call {@link #finish()} after the last one.
     *
     * @param word Word in any letter case
     * @param lean Lean in hundredths of a nat
     */
    void add(final String word, final int lean) {
        if (mCount == mLeans.length) mLeans = Arrays.copyOf(mLeans, mCount * 2);
        mLeans[mCount++] = ((long) hash(word) << 32) | (lean & 0xffffffffL);
    }

    /**
     * Makes the added words searchable.
     */
    void finish() {
        mLeans = Arrays.copyOf(mLeans, mCount);
        Arrays.sort(mLeans);
    }

    /**
     * Chance that the sentence is in English.
     *
     * @param previousWords Words before the swipe, nearest first
     * @param englishKeyboard True when the active keyboard language is English
     * @return A value between 0 and 1, never at either end
     */
    double chanceOfEnglish(final String[] previousWords, final boolean englishKeyboard) {
        final double prior = englishKeyboard ? PRIOR_ENGLISH_KEYBOARD : PRIOR_OTHER_KEYBOARD;
        double odds = Math.log(prior / (1 - prior));
        for (int i = 0; i < previousWords.length && i < CONTEXT_WORDS; ++i) {
            odds += Math.max(-MAX_EVIDENCE, Math.min(MAX_EVIDENCE, leanOf(previousWords[i])));
        }
        final double chance = 1 / (1 + Math.exp(-odds));
        return Math.max(MIN_CHANCE, Math.min(1 - MIN_CHANCE, chance));
    }

    /**
     * Points a candidate gains in a sentence. The decoder already counts both languages in equal
     * parts, so this is zero when nothing is known about the sentence or the word.
     *
     * @param word Candidate
     * @param chanceOfEnglish Result of {@link #chanceOfEnglish}
     * @return Nats to add to the decoder score
     */
    float bonus(final String word, final double chanceOfEnglish) {
        final double ratio = Math.exp(leanOf(word));
        return (float) Math.log(2 * (1 - chanceOfEnglish + chanceOfEnglish * ratio) / (1 + ratio));
    }

    private double leanOf(final String word) {
        final int hash = hash(word);
        final int at = Arrays.binarySearch(mLeans, (long) hash << 32);
        final int first = at < 0 ? -at - 1 : at;
        // Leans of the same word sort together; the first one is enough.
        if (first == mLeans.length || (int) (mLeans[first] >> 32) != hash) return 0;
        return (int) mLeans[first] * LEAN_SCALE;
    }

    private static int hash(final String word) {
        return word.toLowerCase(Locale.ROOT).hashCode();
    }
}
