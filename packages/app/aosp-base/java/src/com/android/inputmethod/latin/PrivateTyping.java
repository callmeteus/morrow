package com.android.inputmethod.latin;

import android.view.inputmethod.EditorInfo;

import com.android.inputmethod.latin.utils.InputTypeUtils;

/**
 * Knows whether the current text field is private, so nothing typed in it is learned, logged or
 * sent. A field is private when the app asks for incognito typing or when it holds a password.
 */
public final class PrivateTyping {
    // The swipe decoder and the log writers read this from their own threads.
    private static volatile boolean sActive;

    private PrivateTyping() {}

    /**
     * Records the field that is about to receive text. Call it before anything is typed there.
     *
     * @param editorInfo Field that gets the focus, or null when there is none
     */
    public static void onStartInput(final EditorInfo editorInfo) {
        sActive = editorInfo != null && isPrivate(editorInfo.inputType, editorInfo.imeOptions);
        // Letters left over from the last field must not join the first word of this one.
        CollectorHooks.onFieldChanged();
    }

    /**
     * Tells whether typed text must leave no trace right now.
     *
     * @return true in an incognito or password field
     */
    public static boolean isActive() {
        return sActive;
    }

    /**
     * Tells whether the app asked the keyboard not to learn, as browsers do in incognito tabs.
     *
     * @param imeOptions Options of the field, from {@link EditorInfo#imeOptions}
     * @return true when the incognito indicator must be shown
     */
    public static boolean isIncognito(final int imeOptions) {
        return (imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
    }

    /**
     * Tells whether a field is incognito or holds a password.
     *
     * @param inputType Type of the field, from {@link EditorInfo#inputType}
     * @param imeOptions Options of the field, from {@link EditorInfo#imeOptions}
     * @return true when nothing typed in the field may be kept
     */
    static boolean isPrivate(final int inputType, final int imeOptions) {
        return isIncognito(imeOptions) || InputTypeUtils.isPasswordInputType(inputType)
                || InputTypeUtils.isVisiblePasswordInputType(inputType);
    }
}
