package com.android.inputmethod.latin;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

    private static SwipeLanguage language() {
        return VocabularyDictionary.languageOf(
                Arrays.asList(new VocabularyDictionary.Entry("deploy", 120, null),
                        new VocabularyDictionary.Entry("crush", 115, "pt"),
                        new VocabularyDictionary.Entry("blz", 115, "pt")),
                Arrays.asList("tá", "to", "we", "want", "eu", "deploy", "has", "crush"),
                Arrays.asList(-999, 534, 999, 999, -999, 700, 999, 928));
    }

    private static SwipeRescorer rescorer(final String pairs) throws IOException {
        final SwipeRescorer rescorer = new SwipeRescorer(language());
        rescorer.load(new StringReader(pairs));
        return rescorer;
    }

    @Test
    public void previousWordDecidesBetweenCloseCandidates() throws IOException {
        final SwipeRescorer rescorer = rescorer("não\testá\t120\n<s>\teste\t700\n");
        assertArrayEquals(new String[] { "está", "esta" }, rescorer.rank(new String[] { "Não" }, false, WORDS, SCORES, 2));
        assertArrayEquals(new String[] { "este", "esta", "está" },
                rescorer.rank(new String[] { SwipeRescorer.SENTENCE_START }, false, WORDS, SCORES, 3));
    }

    @Test
    public void unknownContextAndDamagedLinesKeepTheDecoderOrder() throws IOException {
        final SwipeRescorer rescorer = rescorer("não\testá\tx\nbroken\n");
        assertArrayEquals(WORDS, rescorer.rank(new String[] { "não" }, false, WORDS, SCORES, 5));
        assertArrayEquals(WORDS, rescorer.rank(new String[0], false, WORDS, SCORES, 3));
        assertEquals(0, rescorer.rank(new String[] { "não" }, false, new String[0], new float[10], 3).length);
    }

    @Test
    public void sentenceLanguageDecidesBetweenPortugueseAndEnglish() throws IOException {
        final SwipeRescorer rescorer = rescorer("");
        final String[] words = { "tá", "to" };
        final float[] close = { -1.0f, -1.2f };
        assertEquals("to", rescorer.rank(new String[] { "want", "we" }, false, words, close, 2)[0]);
        assertEquals("tá", rescorer.rank(new String[] { "eu" }, false, words, close, 2)[0]);
        final String[] reversed = { "to", "tá" };
        assertEquals("tá", rescorer.rank(new String[] { "eu" }, false, reversed, close, 2)[0]);
        // A clear swipe wins even against the language of the sentence.
        final float[] clear = { -1.0f, -12.0f };
        assertEquals("tá", rescorer.rank(new String[] { "want" }, false, words, clear, 2)[0]);
    }

    @Test
    public void vocabularyAndUnknownWordsFitBothLanguages() {
        final SwipeLanguage language = language();
        final double portuguese = language.chanceOfEnglish(new String[] { "eu" }, false);
        assertEquals(0f, language.bonus("deploy", portuguese), 1e-6f);
        assertEquals(0f, language.bonus("Gigabrain", portuguese), 1e-6f);
        assertEquals(0f, language.bonus("crush", portuguese), 1e-6f);
        assertTrue(language.bonus("blz", portuguese) > 0);
        assertEquals(0.7, language.chanceOfEnglish(new String[] { "Gigabrain" }, true), 1e-6);
    }

    @Test
    public void shippedListKnowsTheMostCommonWordsOfBothLanguages() throws IOException {
        final java.util.Map<String, Integer> leans = new java.util.HashMap<>();
        for (final String line : java.nio.file.Files.readAllLines(
                java.nio.file.Paths.get("java/res/raw/swipe_words.tsv"))) {
            final String[] f = line.split("\t");
            leans.put(f[0], Integer.parseInt(f[2]));
        }
        for (final String word : "of he by an we to is are have been can".split(" ")) {
            assertTrue(word, leans.getOrDefault(word, -1) > 0);
        }
        for (final String word : "que não você está ele uma fazer".split(" ")) {
            assertTrue(word, leans.getOrDefault(word, 1) < 0);
        }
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
