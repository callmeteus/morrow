/*
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.inputmethod.latin;

import android.content.Context;
import android.util.Log;

import com.android.inputmethod.annotations.ExternallyReferenced;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.annotation.Nullable;

/**
 * Words the main dictionary lacks: chat, technology, infrastructure and the furry fandom.
 *
 * <p>One file, {@code raw/extra_words.tsv}, feeds both the typing corrections and the swipe
 * decoder. Each line is a word, its frequency (0..255) and, for words that only make sense in
 * Portuguese, the language {@code pt}.
 */
public class VocabularyDictionary extends ExpandableBinaryDictionary {
    private static final String TAG = "VocabularyDictionary";
    private static final String NAME = "vocabulary";
    /**
     * Lean of a word that only exists in Portuguese, in hundredths of a nat.
     */
    private static final int PORTUGUESE_LEAN = -999;

    /**
     * One line of the vocabulary file.
     */
    static final class Entry {
        final String mWord;
        final int mFrequency;
        /**
         * Language the word is limited to, or null when it fits every language.
         */
        @Nullable final String mLanguage;

        Entry(final String word, final int frequency, @Nullable final String language) {
            mWord = word;
            mFrequency = frequency;
            mLanguage = language;
        }
    }

    protected VocabularyDictionary(final Context context, final Locale locale,
            final File dictFile, final String name) {
        super(context, getDictName(name, locale, dictFile), locale, Dictionary.TYPE_VOCABULARY,
                dictFile);
        // An app update can change the words, so the stored copy is never trusted.
        setNeedsToRecreate();
        reloadDictionaryIfRequired();
    }

    /**
     * Creates the dictionary. {@link DictionaryFacilitatorImpl} calls this through reflection.
     *
     * @param context Any context of the keyboard
     * @param locale Language being typed
     * @param dictFile File to store it in, or null for the default one
     * @param dictNamePrefix Prefix of the stored file name
     * @param account Unused, the words are the same for everyone
     * @return The dictionary, filled in the background
     */
    @ExternallyReferenced
    public static VocabularyDictionary getDictionary(final Context context, final Locale locale,
            final File dictFile, final String dictNamePrefix, @Nullable final String account) {
        return new VocabularyDictionary(context, locale, dictFile, dictNamePrefix + NAME);
    }

    @Override
    protected void loadInitialContentsLocked() {
        for (final Entry entry : load(mContext)) {
            if (entry.mLanguage != null && !entry.mLanguage.equals(mLocale.getLanguage())) continue;
            runGCIfRequiredLocked(true /* mindsBlockByGC */);
            addUnigramLocked(entry.mWord, entry.mFrequency, null /* shortcutTarget */,
                    0 /* shortcutFreq */, false /* isNotAWord */, false /* isPossiblyOffensive */,
                    BinaryDictionary.NOT_A_VALID_TIMESTAMP);
        }
    }

    /**
     * Reads the vocabulary shipped with the app.
     *
     * @param context Any context of the keyboard
     * @return Its entries, empty when the file cannot be read
     */
    static List<Entry> load(final Context context) {
        try (Reader reader = new InputStreamReader(
                context.getResources().openRawResource(R.raw.extra_words),
                StandardCharsets.UTF_8)) {
            return parse(reader);
        } catch (IOException e) {
            Log.e(TAG, "vocabulary unavailable", e);
            return new ArrayList<>();
        }
    }

    /**
     * Parses vocabulary lines.
     *
     * @param reader Source of the lines
     * @return One entry per line
     * @throws IOException When the source cannot be read
     */
    static List<Entry> parse(final Reader reader) throws IOException {
        final List<Entry> out = new ArrayList<>();
        final BufferedReader lines = new BufferedReader(reader);
        String line;
        while ((line = lines.readLine()) != null) {
            final String[] f = line.trim().split("\t");
            if (f.length < 2) continue;
            out.add(new Entry(f[0], Integer.parseInt(f[1]), f.length > 2 ? f[2] : null));
        }
        return out;
    }

    /**
     * Builds the language of every swipe word. Vocabulary words fit both languages unless their
     * line says Portuguese, so "deploy" costs nothing in a Portuguese sentence.
     *
     * @param entries Vocabulary, which wins over the list
     * @param words Swipe words
     * @param leans Lean of each swipe word, see {@link SwipeLanguage}
     * @return The language of all words
     */
    static SwipeLanguage languageOf(final List<Entry> entries, final List<String> words,
            final List<Integer> leans) {
        final SwipeLanguage language = new SwipeLanguage();
        final Map<String, Integer> ours = new HashMap<>();
        for (final Entry entry : entries) {
            ours.put(entry.mWord.toLowerCase(Locale.ROOT),
                    entry.mLanguage == null ? 0 : PORTUGUESE_LEAN);
        }
        for (int i = 0; i < words.size(); i++) {
            final String key = words.get(i).toLowerCase(Locale.ROOT);
            // "crush" is Portuguese slang and an English word: it fits both.
            if (!ours.containsKey(key)) language.add(key, leans.get(i));
            else if (leans.get(i) > 0) ours.put(key, 0);
        }
        for (final Map.Entry<String, Integer> e : ours.entrySet()) {
            language.add(e.getKey(), e.getValue());
        }
        language.finish();
        return language;
    }

    /**
     * Adds the vocabulary to the swipe words. A word already there keeps its place, gets the
     * spelling of this file and is never lowered.
     *
     * @param entries Vocabulary to add
     * @param words Swipe words, extended in place
     * @param freqs Frequency of each swipe word, extended in place
     */
    static void mergeInto(final List<Entry> entries, final List<String> words,
            final List<Integer> freqs) {
        final Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < words.size(); i++) {
            // The list is sorted by frequency: keep the most common spelling of each word.
            final String key = words.get(i).toLowerCase(Locale.ROOT);
            if (!index.containsKey(key)) index.put(key, i);
        }
        for (final Entry entry : entries) {
            // "kkk" stays on one key, so there is nothing to swipe.
            if (entry.mWord.chars().distinct().count() < 2) continue;
            final Integer known = index.get(entry.mWord.toLowerCase(Locale.ROOT));
            if (known == null) {
                words.add(entry.mWord);
                freqs.add(entry.mFrequency);
            } else {
                words.set(known, entry.mWord);
                freqs.set(known, Math.max(freqs.get(known), entry.mFrequency));
            }
        }
    }
}
