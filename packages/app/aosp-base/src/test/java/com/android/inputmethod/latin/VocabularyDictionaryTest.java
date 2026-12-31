package com.android.inputmethod.latin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The words shared by the corrector and the swipe decoder.
 */
public class VocabularyDictionaryTest {
    @Test
    public void mergeAddsNewWordsAndNeverLowersKnownOnes() throws Exception {
        final List<String> words = new ArrayList<>(Arrays.asList("casa", "VC", "log"));
        final List<Integer> freqs = new ArrayList<>(Arrays.asList(200, 100, 140));
        VocabularyDictionary.mergeInto(VocabularyDictionary.parse(new StringReader(
                "vc\t150\tpt\nfursona\t125\nlog\t90\nkkk\t135\tpt\n")), words, freqs);
        assertEquals(Arrays.asList("casa", "vc", "log", "fursona"), words);
        assertEquals(Arrays.asList(200, 150, 140, 125), freqs);
    }

    @Test
    public void shippedFileIsValidAndHasNoRepeatedWord() throws Exception {
        final List<VocabularyDictionary.Entry> entries = VocabularyDictionary.parse(
                new InputStreamReader(Files.newInputStream(
                        Paths.get("java/res/raw/extra_words.tsv")), StandardCharsets.UTF_8));
        final Set<String> seen = new HashSet<>();
        for (final VocabularyDictionary.Entry e : entries) {
            assertTrue(e.mWord, seen.add(e.mWord.toLowerCase()));
            assertTrue(e.mWord, e.mFrequency > 0 && e.mFrequency < 256);
        }
        assertTrue(seen.containsAll(Arrays.asList("furry", "kubernetes", "vcs")));
    }
}
