package com.android.inputmethod.latin;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Finds the emojis that match a word, for the suggestion strip. The words come from
 * {@code raw/emoji_words.tsv}, built by {@code packages/ai-model/emoji-words}.
 */
public final class EmojiSuggestions {
    private static final String TAG = "EmojiSuggestions";
    private static volatile Map<String, List<String>> sEmojisByWord = Collections.emptyMap();

    private EmojiSuggestions() {}

    /**
     * Reads the list on its own thread. Until it is ready there are no emoji suggestions.
     *
     * @param context Any context of the keyboard
     */
    public static void init(final Context context) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            try (Reader reader = new InputStreamReader(
                    app.getResources().openRawResource(R.raw.emoji_words),
                    StandardCharsets.UTF_8)) {
                sEmojisByWord = parse(reader);
            } catch (IOException e) {
                Log.e(TAG, "emoji words unavailable", e);
            }
        }, TAG).start();
    }

    /**
     * Finds the emojis of a word. Accents may be missing, as in "cafe".
     *
     * @param word Word as typed, or null
     * @return Its emojis, best first, or an empty list
     */
    public static List<String> find(final String word) {
        return find(sEmojisByWord, word);
    }

    static List<String> find(final Map<String, List<String>> emojisByWord, final String word) {
        if (word == null || word.isEmpty()) return Collections.emptyList();
        List<String> emojis = emojisByWord.get(word.toLowerCase(Locale.ROOT));
        if (emojis == null) emojis = emojisByWord.get(WordFold.fold(word));
        return emojis == null ? Collections.emptyList() : emojis;
    }

    /**
     * Picks the word that was just finished with a space.
     *
     * @param textBeforeCursor Text on the left of the cursor, or null
     * @return The word, or an empty string when the text does not end with a word and one space
     */
    static String finishedWord(final CharSequence textBeforeCursor) {
        if (textBeforeCursor == null) return "";
        final int end = textBeforeCursor.length() - 1;
        if (end < 1 || textBeforeCursor.charAt(end) != ' ') return "";
        int start = end;
        while (start > 0 && (Character.isLetter(textBeforeCursor.charAt(start - 1))
                || textBeforeCursor.charAt(start - 1) == '-')) {
            start--;
        }
        return textBeforeCursor.subSequence(start, end).toString();
    }

    static Map<String, List<String>> parse(final Reader reader) throws IOException {
        final Map<String, List<String>> exact = new HashMap<>();
        final Map<String, List<String>> folded = new HashMap<>();
        final BufferedReader lines = new BufferedReader(reader);
        String line;
        while ((line = lines.readLine()) != null) {
            final String[] fields = line.split("\t");
            if (fields.length != 2) continue;
            final List<String> emojis = Arrays.asList(fields[1].split(" "));
            exact.put(fields[0], emojis);
            folded.putIfAbsent(WordFold.fold(fields[0]), emojis);
        }
        // A word spelled exactly wins over another one that only matches without its accents.
        folded.putAll(exact);
        return folded;
    }
}
