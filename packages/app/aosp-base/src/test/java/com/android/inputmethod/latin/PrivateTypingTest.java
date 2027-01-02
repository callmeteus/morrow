package com.android.inputmethod.latin;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;

import org.junit.Test;

public class PrivateTypingTest {
    private static final int TEXT = InputType.TYPE_CLASS_TEXT;

    @Test
    public void commonTextIsNotPrivate() {
        assertFalse(PrivateTyping.isPrivate(TEXT, EditorInfo.IME_ACTION_SEND));
    }

    @Test
    public void incognitoFieldIsPrivate() {
        final int options = EditorInfo.IME_ACTION_SEARCH
                | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        assertTrue(PrivateTyping.isIncognito(options));
        assertTrue(PrivateTyping.isPrivate(TEXT, options));
    }

    @Test
    public void everyPasswordFieldIsPrivate() {
        final int[] types = {
                TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
                TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        };
        for (final int type : types) {
            assertTrue("type " + type, PrivateTyping.isPrivate(type, 0));
            assertFalse("a password is not incognito", PrivateTyping.isIncognito(0));
        }
    }
}
