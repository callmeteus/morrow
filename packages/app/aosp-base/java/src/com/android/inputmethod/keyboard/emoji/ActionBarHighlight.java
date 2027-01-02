/*
 * gti.dev: highlights the active tab in the shared emoji/GIF action bar.
 */

package com.android.inputmethod.keyboard.emoji;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import com.android.inputmethod.latin.R;

/**
 * Colors the action bar shared by the emoji and GIF panels from the current keyboard theme.
 */
public final class ActionBarHighlight {
    private static final int[] TABS = {
            R.id.emoji_keyboard_emoji, R.id.emoji_keyboard_gif, R.id.emoji_keyboard_kaomoji
    };
    // Above this luminance black has more contrast than white.
    private static final double LIGHT_LUMINANCE = 0.18;

    private ActionBarHighlight() {}

    /**
     * Marks one tab as active and gives every button the colors of the theme.
     *
     * @param bar the action bar, or null when the panel has none
     * @param activeTabId view id of the tab whose panel is on screen
     */
    public static void setActive(final View bar, final int activeTabId) {
        if (bar == null) return;
        final int textColor = getTextColor(bar.getContext());
        final int accentColor = getThemeColor(bar.getContext(), R.attr.emojiTabHighlightColor);
        final int onAccentColor = getOnAccentColor(bar.getContext());
        setColor(bar.findViewById(R.id.emoji_keyboard_alphabet_left), textColor);
        setColor(bar.findViewById(R.id.emoji_keyboard_delete), textColor);
        for (final int id : TABS) {
            final View tab = bar.findViewById(id);
            if (tab == null) continue;
            final boolean active = id == activeTabId;
            if (active) {
                tab.setBackgroundResource(R.drawable.tools_pill_active_bg);
                tab.setBackgroundTintList(ColorStateList.valueOf(accentColor));
            } else {
                tab.setBackground(null);
            }
            setColor(tab, active ? onAccentColor : textColor);
        }
    }

    /**
     * Reads the color of the key labels.
     *
     * @param context context with the keyboard theme applied
     * @return the label color, readable on the keyboard background
     */
    public static int getTextColor(final Context context) {
        final TypedArray a = context.obtainStyledAttributes(null,
                new int[] { R.attr.keyTextColor }, R.attr.emojiPalettesViewStyle, 0);
        final int color = a.getColor(0, Color.WHITE);
        a.recycle();
        return color;
    }

    /**
     * Picks the color for an icon or text drawn over the highlight color of the theme.
     *
     * @param context context with the keyboard theme applied
     * @return black over a light highlight, white over a dark one
     */
    public static int getOnAccentColor(final Context context) {
        final int accentColor = getThemeColor(context, R.attr.emojiTabHighlightColor);
        return ColorUtils.calculateLuminance(accentColor) > LIGHT_LUMINANCE
                ? Color.BLACK : Color.WHITE;
    }

    private static int getThemeColor(final Context context, final int attr) {
        final TypedArray a = context.obtainStyledAttributes(new int[] { attr });
        final int color = a.getColor(0, Color.GRAY);
        a.recycle();
        return color;
    }

    private static void setColor(final View view, final int color) {
        if (view instanceof TextView) {
            ((TextView) view).setTextColor(color);
        } else if (view instanceof ImageView) {
            ((ImageView) view).setImageTintList(ColorStateList.valueOf(color));
        }
    }
}
