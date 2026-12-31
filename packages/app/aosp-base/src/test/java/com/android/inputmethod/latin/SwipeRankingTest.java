package com.android.inputmethod.latin;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Covers the parts of swipe typing that decide which word wins without the native decoder.
 */
public class SwipeRankingTest {
    private static final String[] WORDS = { "esta", "está", "este" };
    private static final float[] SCORES = { -1.0f, -1.5f, -6.0f };

    private static SwipeRescorer rescorer(final String pairs) throws IOException {
        final SwipeRescorer rescorer = new SwipeRescorer();
        rescorer.load(new StringReader(pairs));
        return rescorer;
    }

    @Test
    public void previousWordDecidesBetweenCloseCandidates() throws IOException {
        final SwipeRescorer rescorer = rescorer("não\testá\t120\n<s>\teste\t700\n");
        assertArrayEquals(new String[] { "está", "esta" }, rescorer.rank("Não", WORDS, SCORES, 2));
        assertArrayEquals(new String[] { "este", "esta", "está" },
                rescorer.rank(SwipeRescorer.SENTENCE_START, WORDS, SCORES, 3));
    }

    @Test
    public void unknownContextAndDamagedLinesKeepTheDecoderOrder() throws IOException {
        final SwipeRescorer rescorer = rescorer("não\testá\tx\nbroken\n");
        assertArrayEquals(WORDS, rescorer.rank("não", WORDS, SCORES, 5));
        assertArrayEquals(WORDS, rescorer.rank(null, WORDS, SCORES, 3));
        assertEquals(0, rescorer.rank("não", new String[0], new float[10], 3).length);
    }

    @Test
    public void letterAreaIgnoresTheSpaceBarRow() {
        // Four rows of 100 px, letters on the first three.
        final SwipeLetterArea area = new SwipeLetterArea(0, 0, 1000, 300);
        assertEquals(0.5f, area.y(150), 1e-6f);
        assertEquals(0.3f, area.aspect(), 1e-6f);
        assertEquals(0.1f, area.width(100), 1e-6f);
    }

    @Test
    public void customWordsJoinTheVocabulary() {
        final List<String> words = new ArrayList<>(Arrays.asList("que", "casa", "Casa"));
        final List<Integer> freqs = new ArrayList<>(Arrays.asList(230, 100, 80));
        SwipeUserWords.merge(words, freqs, Arrays.asList("Gigabrain", "duas palavras", null),
                Collections.singletonMap("fuzzly", 2));
        assertEquals(Arrays.asList("que", "casa", "Casa", "Gigabrain", "fuzzly"), words);
        assertEquals(Arrays.asList(230, 100, 80, 160, 146), freqs);
    }

    @Test
    public void usingAKnownWordRaisesItWithoutDuplicates() {
        final List<String> words = new ArrayList<>(Arrays.asList("que", "casa", "Casa"));
        final List<Integer> freqs = new ArrayList<>(Arrays.asList(250, 100, 80));
        final java.util.Map<String, Integer> learned = new java.util.HashMap<>();
        learned.put("casa", 3);
        learned.put("que", 100000);
        SwipeUserWords.merge(words, freqs, Collections.<String>emptyList(), learned);
        assertEquals(3, words.size());
        assertEquals(Arrays.asList(255, 108, 80), freqs);
        assertFalse(words.contains("fuzzly"));
    }
}
