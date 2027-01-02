package com.android.inputmethod.latin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public class EmojiSuggestionsTest {
    private static Map<String, List<String>> words() throws IOException {
        return EmojiSuggestions.parse(new StringReader(
                "casa\tA B\ncafé\tC\navó\tD\navô\tE\nbroken line\n"));
    }

    @Test
    public void findsWordInAnyCaseAndWithoutAccents() throws IOException {
        assertEquals(Arrays.asList("A", "B"), EmojiSuggestions.find(words(), "Casa"));
        assertEquals(Arrays.asList("C"), EmojiSuggestions.find(words(), "cafe"));
    }

    @Test
    public void exactAccentWins() throws IOException {
        assertEquals(Arrays.asList("E"), EmojiSuggestions.find(words(), "avô"));
        assertEquals(Arrays.asList("D"), EmojiSuggestions.find(words(), "avó"));
    }

    @Test
    public void unknownWordHasNoEmoji() throws IOException {
        assertTrue(EmojiSuggestions.find(words(), "cas").isEmpty());
        assertTrue(EmojiSuggestions.find(words(), "").isEmpty());
        assertTrue(EmojiSuggestions.find(words(), null).isEmpty());
    }

    @Test
    public void finishedWordNeedsOneSpaceAfterIt() {
        assertEquals("casa", EmojiSuggestions.finishedWord("minha casa "));
        assertEquals("", EmojiSuggestions.finishedWord("minha casa"));
        assertEquals("", EmojiSuggestions.finishedWord("minha casa. "));
        assertEquals("", EmojiSuggestions.finishedWord("casa  "));
        assertEquals("", EmojiSuggestions.finishedWord(" "));
        assertEquals("", EmojiSuggestions.finishedWord(null));
    }
}
