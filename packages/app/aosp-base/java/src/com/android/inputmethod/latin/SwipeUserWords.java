/*
 * gti.dev: words the user taught the keyboard, for the swipe decoder.
 */
package com.android.inputmethod.latin;

import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.provider.UserDictionary;
import android.util.Log;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Collects the personal dictionary and the learned words and merges them into the swipe vocabulary.
 */
public final class SwipeUserWords {
    private static final String TAG = "SwipeUserWords";

    /**
     * Frequency of a word added by hand to the personal dictionary, on the 0..255 vocabulary scale.
     */
    static final int PERSONAL_FREQ = 160;
    private static final int LEARNED_BASE = 130;
    private static final int LEARNED_STEP = 8;
    private static final int LEARNED_MAX = 190;
    private static final int KNOWN_MAX_BOOST = 24;

    private static boolean sObserving;

    private SwipeUserWords() {
        // Static helpers only.
    }

    /**
     * Merges user words into the vocabulary. A word already present is only raised; a new word
     * enters strong enough to be swiped at once, but below the most common words.
     *
     * @param words Vocabulary, extended in place
     * @param freqs Frequency of each word, 0..255, extended in place
     * @param personal Words from the personal dictionary, with the user's own capital letters
     * @param learned Lower-case words the user wrote, with how many times
     */
    static void merge(final List<String> words, final List<Integer> freqs,
            final Iterable<String> personal, final Map<String, Integer> learned) {
        final Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < words.size(); i++) {
            // The list is sorted by frequency: keep the most common spelling of each word.
            final String key = words.get(i).toLowerCase(Locale.ROOT);
            if (!index.containsKey(key)) index.put(key, i);
        }
        final Map<String, String> added = new LinkedHashMap<>();
        for (final String word : personal) {
            if (word == null || word.trim().isEmpty() || word.indexOf(' ') >= 0) continue;
            added.put(word.toLowerCase(Locale.ROOT), word);
        }
        for (final Map.Entry<String, String> e : added.entrySet()) {
            final Integer known = index.get(e.getKey());
            if (known != null && words.get(known).equals(e.getValue())) {
                freqs.set(known, Math.max(freqs.get(known), PERSONAL_FREQ));
            } else {
                words.add(e.getValue());
                freqs.add(PERSONAL_FREQ);
            }
        }
        for (final Map.Entry<String, Integer> e : learned.entrySet()) {
            if (added.containsKey(e.getKey())) continue;
            final int count = e.getValue();
            final Integer known = index.get(e.getKey());
            if (known != null) {
                final int boost = (int) (4 * Math.log(1 + count) / Math.log(2));
                freqs.set(known, Math.min(255,
                        freqs.get(known) + Math.min(KNOWN_MAX_BOOST, boost)));
            } else {
                words.add(e.getKey());
                freqs.add(Math.min(LEARNED_MAX, LEARNED_BASE + LEARNED_STEP * count));
            }
        }
    }

    /**
     * Reads the Android personal dictionary.
     *
     * @param context Any context of the keyboard
     * @return Its words, empty when the system denies access
     */
    static List<String> personalWords(final Context context) {
        final List<String> out = new java.util.ArrayList<>();
        try (Cursor c = context.getContentResolver().query(UserDictionary.Words.CONTENT_URI,
                new String[] { UserDictionary.Words.WORD }, null, null, null)) {
            while (c != null && c.moveToNext()) out.add(c.getString(0));
        } catch (RuntimeException e) {
            Log.e(TAG, "personal dictionary unavailable", e);
        }
        return out;
    }

    /**
     * Runs a callback whenever the personal dictionary changes. Later calls do nothing.
     *
     * @param context Any context of the keyboard
     * @param onChange Called on a background thread
     */
    static synchronized void observe(final Context context, final Runnable onChange) {
        if (sObserving) return;
        sObserving = true;
        context.getApplicationContext().getContentResolver().registerContentObserver(
                UserDictionary.Words.CONTENT_URI, true, new ContentObserver(null) {
                    @Override
                    public void onChange(final boolean selfChange) {
                        new Thread(onChange, "personal-dictionary-changed").start();
                    }
                });
    }
}
