/*
 * Copyright (C) 2011 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.inputmethod.latin.suggestions;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.core.view.ViewCompat;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.View.OnLongClickListener;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.inputmethod.InlineSuggestion;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.inputmethod.accessibility.AccessibilityUtils;
import com.android.inputmethod.keyboard.Keyboard;
import com.android.inputmethod.keyboard.MainKeyboardView;
import com.android.inputmethod.keyboard.MoreKeysPanel;
import com.android.inputmethod.keyboard.emoji.ActionBarHighlight;
import com.android.inputmethod.latin.AudioAndHapticFeedbackManager;
import com.android.inputmethod.latin.R;
import com.android.inputmethod.latin.SuggestedWords;
import com.android.inputmethod.latin.SuggestedWords.SuggestedWordInfo;
import com.android.inputmethod.latin.clipboard.ClipboardSuggestion;
import com.android.inputmethod.latin.common.Constants;
import com.android.inputmethod.latin.define.DebugFlags;
import com.android.inputmethod.latin.settings.Settings;
import com.android.inputmethod.latin.settings.SettingsValues;
import com.android.inputmethod.latin.suggestions.MoreSuggestionsView.MoreSuggestionsListener;
import com.android.inputmethod.latin.utils.ImportantNoticeUtils;
import com.android.inputmethod.latin.utils.SplitKeyboardUtils;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public final class SuggestionStripView extends RelativeLayout implements OnClickListener,
        OnLongClickListener {
    public interface Listener {
        public void showImportantNoticeContents();
        public void pickSuggestionManually(SuggestedWordInfo word);
        public void onCodeInput(int primaryCode, int x, int y, boolean isKeyRepeat);
        public void toggleSplitKeyboard();
        public void toggleFloatingKeyboard();
        public void pickClipboardSuggestion(ClipboardSuggestion suggestion,
                ClipboardSuggestion.Match match);

        /**
         * Writes an emoji in place of the word being typed, or after the finished one.
         *
         * @param emoji Emoji picked by the user
         */
        public void pickEmojiSuggestion(String emoji);
    }

    private static final float EMOJI_SUGGESTION_TEXT_SIZE_IN_DIP = 20.0f;
    private static final float EMOJI_SUGGESTION_WIDTH_IN_DIP = 40.0f;
    private final int mEmojiSuggestionWidth;

    static final boolean DBG = DebugFlags.DEBUG_ENABLED;
    private static final float DEBUG_INFO_TEXT_SIZE_IN_DIP = 6.0f;
    private static final int TOOL_KEY_ALPHA_ON = 255;
    // gti.dev: mic icon stays inside the circle during dictation.
    private Drawable mVoiceIcon;
    // gti.dev: pulsing mic circle driven by the measured voice RMS.
    private float mVoiceRms;
    private PulsingCircleDrawable mVoiceCircle;
    private final Handler mVoicePulseHandler = new Handler(Looper.getMainLooper());
    private boolean mVoicePulsing;
    private float mVoiceSmooth;
    private final Runnable mVoicePulseRunnable = new Runnable() {
        @Override public void run() {
            if (mVoiceCircle == null) return;
            // gti.dev: ease toward the target level instead of jumping to the raw
            // RMS. The circle grows and shrinks smoothly and never clips.
            final float target = Math.min(1f, mVoiceRms * 8f);
            mVoiceSmooth += (target - mVoiceSmooth) * 0.18f;
            mVoiceCircle.setLevel(mVoiceSmooth);
            mVoiceRms *= 0.85f;
            if (mVoicePulsing) mVoicePulseHandler.postDelayed(this, 32L);
        }
    };
    // gti.dev: trailing ellipsis animation after the mic is released.
    private final Handler mEllipsisHandler = new Handler(Looper.getMainLooper());
    private Runnable mEllipsisRunnable;
    private static final int TOOL_KEY_ALPHA_OFF = 128;
    private static final String SENSITIVE_CLIPBOARD_LABEL = "\u2022\u2022\u2022\u2022\u2022\u2022";

    private final ViewGroup mSuggestionsStrip;
    // Stays on screen over the toolbar and the suggestions while the app asks for incognito typing.
    private final ImageView mIncognitoIcon;
    // gti.dev: the icon-only toolbar shown when no word is being composed (Gboard style).
    private final View mToolbar;
    private boolean mShowWordSuggestions = false;
    private final ImageButton mVoiceKey;
    // gti.dev: Gboard-style toolbar buttons.
    private final ImageButton mMoreKey;
    private final ImageButton mSettingsKey;
    private final ImageButton mTranslateKey;
    private final ImageButton mClipboardKey;
    private final int mDockedStripMargin;
    private final View mImportantNoticeStrip;
    private final InlineSuggestionsStrip mInlineSuggestionsStrip;
    private final ViewGroup mClipboardSuggestionStrip;
    @Nullable
    private ClipboardSuggestion mClipboardSuggestion;
    private boolean mShouldBeVisible = true;
    private boolean mIsFullscreenMode;
    MainKeyboardView mMainKeyboardView;

    private final View mMoreSuggestionsContainer;
    private final MoreSuggestionsView mMoreSuggestionsView;
    private final MoreSuggestions.Builder mMoreSuggestionsBuilder;

    private final ArrayList<TextView> mWordViews = new ArrayList<>();
    private final ArrayList<TextView> mDebugInfoViews = new ArrayList<>();
    private final ArrayList<View> mDividerViews = new ArrayList<>();

    Listener mListener;
    private SuggestedWords mSuggestedWords = SuggestedWords.getEmptyInstance();
    private int mStartIndexOfMoreSuggestions;

    private final SuggestionStripLayoutHelper mLayoutHelper;
    private final StripVisibilityGroup mStripVisibilityGroup;

    private static class StripVisibilityGroup {
        private final View mSuggestionStripView;
        private final View mToolbar;
        private final View mSuggestionsStrip;
        private final View mImportantNoticeStrip;
        private final InlineSuggestionsStrip mInlineSuggestionsStrip;
        private final View mClipboardSuggestionStrip;

        public StripVisibilityGroup(final View suggestionStripView, final View toolbar,
                final ViewGroup suggestionsStrip, final View importantNoticeStrip,
                final InlineSuggestionsStrip inlineSuggestionsStrip,
                final View clipboardSuggestionStrip) {
            mSuggestionStripView = suggestionStripView;
            mToolbar = toolbar;
            mSuggestionsStrip = suggestionsStrip;
            mImportantNoticeStrip = importantNoticeStrip;
            mInlineSuggestionsStrip = inlineSuggestionsStrip;
            mClipboardSuggestionStrip = clipboardSuggestionStrip;
            showToolbar();
        }

        public void setLayoutDirection(final boolean isRtlLanguage) {
            final int layoutDirection = isRtlLanguage ? ViewCompat.LAYOUT_DIRECTION_RTL
                    : ViewCompat.LAYOUT_DIRECTION_LTR;
            ViewCompat.setLayoutDirection(mSuggestionStripView, layoutDirection);
            ViewCompat.setLayoutDirection(mSuggestionsStrip, layoutDirection);
            ViewCompat.setLayoutDirection(mImportantNoticeStrip, layoutDirection);
        }

        // gti.dev: idle state - only the icon toolbar (Gboard has no suggestion
        // row until you actually start typing).
        public void showToolbar() {
            mToolbar.setVisibility(VISIBLE);
            mSuggestionsStrip.setVisibility(INVISIBLE);
            mImportantNoticeStrip.setVisibility(INVISIBLE);
            mInlineSuggestionsStrip.setVisibility(INVISIBLE);
            mClipboardSuggestionStrip.setVisibility(INVISIBLE);
        }

        public void showSuggestionsStrip(final boolean showsClipboardSuggestion) {
            final boolean showsInline = mInlineSuggestionsStrip.hasSuggestions();
            final boolean showsClipboard = !showsInline && showsClipboardSuggestion;
            mToolbar.setVisibility(INVISIBLE);
            mSuggestionsStrip.setVisibility(showsInline || showsClipboard ? INVISIBLE : VISIBLE);
            mImportantNoticeStrip.setVisibility(INVISIBLE);
            mInlineSuggestionsStrip.setVisibility(showsInline ? VISIBLE : INVISIBLE);
            mClipboardSuggestionStrip.setVisibility(showsClipboard ? VISIBLE : INVISIBLE);
        }

        public void showImportantNoticeStrip() {
            mToolbar.setVisibility(INVISIBLE);
            mSuggestionsStrip.setVisibility(INVISIBLE);
            mImportantNoticeStrip.setVisibility(VISIBLE);
            mInlineSuggestionsStrip.setVisibility(INVISIBLE);
            mClipboardSuggestionStrip.setVisibility(INVISIBLE);
        }

        public void hideImportantNoticeStrip() {
            mImportantNoticeStrip.setVisibility(INVISIBLE);
        }

        public boolean isShowingImportantNoticeStrip() {
            return mImportantNoticeStrip.getVisibility() == VISIBLE;
        }
    }

    /**
     * Construct a {@link SuggestionStripView} for showing suggestions to be picked by the user.
     * @param context
     * @param attrs
     */
    public SuggestionStripView(final Context context, final AttributeSet attrs) {
        this(context, attrs, R.attr.suggestionStripViewStyle);
    }

    public SuggestionStripView(final Context context, final AttributeSet attrs,
            final int defStyle) {
        super(context, attrs, defStyle);

        final LayoutInflater inflater = LayoutInflater.from(context);
        inflater.inflate(R.layout.suggestions_strip, this);

        mSuggestionsStrip = (ViewGroup)findViewById(R.id.suggestions_strip);
        mToolbar = findViewById(R.id.suggestions_strip_toolbar);
        mEmojiSuggestionWidth = Math.round(
                EMOJI_SUGGESTION_WIDTH_IN_DIP * getResources().getDisplayMetrics().density);
        mIncognitoIcon = findViewById(R.id.suggestions_strip_incognito);
        mIncognitoIcon.setImageTintList(
                ColorStateList.valueOf(ActionBarHighlight.getOnAccentColor(context)));
        mVoiceKey = (ImageButton)findViewById(R.id.suggestions_strip_voice_key);
        mMoreKey = (ImageButton)findViewById(R.id.suggestions_strip_more_key);
        mSettingsKey = (ImageButton)findViewById(R.id.suggestions_strip_settings_key);
        mTranslateKey = (ImageButton)findViewById(R.id.suggestions_strip_translate_key);
        mClipboardKey = (ImageButton)findViewById(R.id.suggestions_strip_clipboard_key);
        mDockedStripMargin =
                ((MarginLayoutParams) mSuggestionsStrip.getLayoutParams()).getMarginStart();
        mImportantNoticeStrip = findViewById(R.id.important_notice_strip);
        mInlineSuggestionsStrip = findViewById(R.id.inline_suggestions_strip);
        mClipboardSuggestionStrip = findViewById(R.id.clipboard_suggestion_strip);
        mStripVisibilityGroup = new StripVisibilityGroup(this, mToolbar, mSuggestionsStrip,
                mImportantNoticeStrip, mInlineSuggestionsStrip, mClipboardSuggestionStrip);

        for (int pos = 0; pos < SuggestedWords.MAX_SUGGESTIONS; pos++) {
            final TextView word = new TextView(context, null, R.attr.suggestionWordStyle);
            word.setContentDescription(getResources().getString(R.string.spoken_empty_suggestion));
            word.setOnClickListener(this);
            word.setOnLongClickListener(this);
            mWordViews.add(word);
            final View divider = inflater.inflate(R.layout.suggestion_divider, null);
            mDividerViews.add(divider);
            final TextView info = new TextView(context, null, R.attr.suggestionWordStyle);
            info.setTextColor(Color.WHITE);
            info.setTextSize(TypedValue.COMPLEX_UNIT_DIP, DEBUG_INFO_TEXT_SIZE_IN_DIP);
            mDebugInfoViews.add(info);
        }

        mLayoutHelper = new SuggestionStripLayoutHelper(
                context, attrs, defStyle, mWordViews, mDividerViews, mDebugInfoViews);

        mMoreSuggestionsContainer = inflater.inflate(R.layout.more_suggestions, null);
        mMoreSuggestionsView = (MoreSuggestionsView)mMoreSuggestionsContainer
                .findViewById(R.id.more_suggestions_view);
        mMoreSuggestionsBuilder = new MoreSuggestions.Builder(context, mMoreSuggestionsView);

        final Resources res = context.getResources();
        mMoreSuggestionsModalTolerance = res.getDimensionPixelOffset(
                R.dimen.config_more_suggestions_modal_tolerance);
        mMoreSuggestionsSlidingDetector = new GestureDetector(
                context, mMoreSuggestionsSlidingListener);

        final TypedArray keyboardAttr = context.obtainStyledAttributes(attrs,
                R.styleable.Keyboard, defStyle, R.style.SuggestionStripView);
        final Drawable iconVoice = keyboardAttr.getDrawable(R.styleable.Keyboard_iconShortcutKey);
        keyboardAttr.recycle();
        mVoiceIcon = iconVoice;
        // gti.dev: the circle pulses while the mic icon stays fixed inside it.
        mVoiceCircle = new PulsingCircleDrawable();
        mVoiceKey.setBackground(mVoiceCircle);
        mVoiceKey.setImageDrawable(iconVoice);
        mVoiceKey.setOnClickListener(this);
        // gti.dev: idle toolbar icons use the color of the key labels, on every theme.
        final ColorStateList toolbarTint = ColorStateList.valueOf(
                ActionBarHighlight.getTextColor(context));
        for (final ImageButton key : new ImageButton[] {
                mVoiceKey, mMoreKey, mSettingsKey, mTranslateKey, mClipboardKey }) {
            key.setImageTintList(toolbarTint);
            if (key != mVoiceKey) key.setOnClickListener(this);
        }
    }

    /**
     * A connection back to the input method.
     * @param listener
     */
    public void setListener(final Listener listener, final View inputView) {
        mListener = listener;
        mMainKeyboardView = (MainKeyboardView)inputView.findViewById(R.id.keyboard_view);
    }

    public void updateVisibility(final boolean shouldBeVisible, final boolean isFullscreenMode) {
        mShouldBeVisible = shouldBeVisible;
        mIsFullscreenMode = isFullscreenMode;
        final boolean isVisible = shouldBeVisible || mInlineSuggestionsStrip.hasSuggestions();
        final int visibility = isVisible ? VISIBLE : (isFullscreenMode ? GONE : INVISIBLE);
        setVisibility(visibility);
        final SettingsValues currentSettingsValues = Settings.getInstance().getCurrent();
        mVoiceKey.setVisibility(currentSettingsValues.mShowsVoiceInputKey ? VISIBLE : INVISIBLE);
        updateSplitKey();
        updateFloatKey();
    }

    /** gti.dev: visual feedback for on-device dictation (active = recording). */
    public void setVoiceInputActive(final boolean active) {
        if (mVoiceKey != null) {
            // gti.dev: keep the mic icon inside the circle; only the circle pulses.
            mVoiceKey.setActivated(active);
            mVoiceKey.setContentDescription(getContext().getString(active
                    ? com.android.inputmethod.latin.R.string.spoken_description_stop_dictation
                    : com.android.inputmethod.latin.R.string.spoken_description_mic));
            // gti.dev: like Gboard, the mic has no circle at rest. The circle is
            // shown only while dictation is active.
            if (mVoiceCircle != null) {
                mVoiceCircle.setActive(active);
                mVoiceCircle.setLevel(0f);
            }
            // gti.dev: pulse the circle with the voice level while recording.
            mVoicePulsing = active;
            mVoicePulseHandler.removeCallbacks(mVoicePulseRunnable);
            if (active) {
                mVoiceRms = 0f;
                mVoiceSmooth = 0f;
                mVoicePulseRunnable.run();
            } else {
                mVoiceSmooth = 0f;
            }
        }
    }

    /** gti.dev: feed the measured microphone level into the pulsing mic circle. */
    public void setVoiceRms(final float rms) {
        mVoiceRms = rms;
    }

    /** gti.dev: show Gboard-style centered status ("Fale agora") during dictation. */
    public void setVoiceInputStatus(final String status) {
        if (mEllipsisRunnable != null) {
            mEllipsisHandler.removeCallbacks(mEllipsisRunnable);
            mEllipsisRunnable = null;
        }
        if (status == null || status.isEmpty()) {
            // gti.dev: the dictation status lives in the important notice strip.
            // Hide it first, otherwise refreshStripVisibility() sees it as still
            // active and bails out early, leaving "Transcrevendo..." stuck.
            mStripVisibilityGroup.hideImportantNoticeStrip();
            refreshStripVisibility();
        } else {
            if (isShowingMoreSuggestionPanel()) dismissMoreSuggestionsPanel();
            mLayoutHelper.layoutImportantNotice(mImportantNoticeStrip, status);
            mStripVisibilityGroup.showImportantNoticeStrip();
            mImportantNoticeStrip.setOnClickListener(this);
            // gti.dev: cycle the trailing dots while the result is being produced.
            final TextView title = mImportantNoticeStrip.findViewById(
                    R.id.important_notice_title);
            if (title != null) {
                mEllipsisRunnable = new Runnable() {
                    int mDots;
                    @Override public void run() {
                        mDots = (mDots + 1) % 4;
                        final StringBuilder text = new StringBuilder(status);
                        while (text.length() > 0 && text.charAt(text.length() - 1) == '.') {
                            text.setLength(text.length() - 1);
                        }
                        for (int i = 0; i < mDots; i++) text.append('.');
                        title.setText(text.toString());
                        mEllipsisHandler.postDelayed(this, 400L);
                    }
                };
                mEllipsisHandler.postDelayed(mEllipsisRunnable, 400L);
            }
        }
    }

    public ColorStateList getToolKeyTintList() {
        return mWordViews.get(0).getTextColors();
    }

    private void updateFloatKey() {
        // gti.dev: the Gboard-style toolbar owns the left edge now; keep the
        // standard margin for the suggestion strip.
        setHorizontalMargins(mSuggestionsStrip, mDockedStripMargin);
        setHorizontalMargins(mImportantNoticeStrip, mDockedStripMargin);
        setHorizontalMargins(mInlineSuggestionsStrip, mDockedStripMargin);
        setHorizontalMargins(mClipboardSuggestionStrip, mDockedStripMargin);
    }

    private static void setHorizontalMargins(final View view, final int margin) {
        final MarginLayoutParams params = (MarginLayoutParams) view.getLayoutParams();
        if (params.getMarginStart() == margin && params.getMarginEnd() == margin) {
            return;
        }
        params.setMargins(margin, params.topMargin, margin, params.bottomMargin);
        params.setMarginStart(margin);
        params.setMarginEnd(margin);
        view.setLayoutParams(params);
    }

    private void updateSplitKey() {
        // gti.dev: split/floating toggles are no longer shown in the strip.
    }

    /**
     * gti.dev: Gboard shows the icon toolbar while the editor is idle and only
     * swaps in word suggestions once text is being composed. LatinIME calls
     * this with the real composing/editor state before pushing suggestions.
     */
    public void setShowWordSuggestions(final boolean showWordSuggestions) {
        if (mShowWordSuggestions == showWordSuggestions) {
            return;
        }
        mShowWordSuggestions = showWordSuggestions;
        refreshStripVisibility();
    }

    /**
     * Shows or hides the incognito indicator at the start of the strip.
     *
     * @param incognito true when the app asked the keyboard not to learn from this field
     */
    public void setIncognito(final boolean incognito) {
        mIncognitoIcon.setVisibility(incognito ? VISIBLE : GONE);
    }

    private void refreshStripVisibility() {
        // The dictation status bar owns the strip while it is on screen.
        if (mStripVisibilityGroup.isShowingImportantNoticeStrip()) {
            return;
        }
        // gti.dev: show the clipboard text as soon as it is available, even with
        // an empty editor. The toolbar returns once the clipboard chip is consumed
        // or the user starts typing.
        if (shouldShowClipboardSuggestion() && !mInlineSuggestionsStrip.hasSuggestions()) {
            mStripVisibilityGroup.showSuggestionsStrip(true /* showsClipboardSuggestion */);
        } else if (!mShowWordSuggestions && !mInlineSuggestionsStrip.hasSuggestions()) {
            mStripVisibilityGroup.showToolbar();
        } else {
            mStripVisibilityGroup.showSuggestionsStrip(false /* showsClipboardSuggestion */);
        }
    }

    /**
     * Shows the suggested words, followed by the emojis that match the current word.
     *
     * @param suggestedWords Words to offer
     * @param emojis Emojis to offer, best first; the ones the phone cannot draw are left out
     * @param isRtlLanguage true when the language is written from right to left
     */
    public void setSuggestions(final SuggestedWords suggestedWords, final List<String> emojis,
            final boolean isRtlLanguage) {
        clear();
        mStripVisibilityGroup.setLayoutDirection(isRtlLanguage);
        mSuggestedWords = suggestedWords;
        mStartIndexOfMoreSuggestions = mLayoutHelper.layoutAndReturnStartIndexOfMoreSuggestions(
                getContext(), mSuggestedWords, mSuggestionsStrip, this,
                emojis.size() * mEmojiSuggestionWidth);
        for (final String emoji : emojis) {
            addEmojiSuggestion(emoji);
        }
        refreshStripVisibility();
    }

    private void addEmojiSuggestion(final String emoji) {
        final TextView view = new TextView(getContext());
        if (!view.getPaint().hasGlyph(emoji)) return;
        view.setText(emoji);
        view.setTextSize(EMOJI_SUGGESTION_TEXT_SIZE_IN_DIP);
        // Emojis that are plain symbols in some fonts take the color of the text.
        view.setTextColor(getToolKeyTintList());
        view.setGravity(Gravity.CENTER);
        view.setTag(emoji);
        view.setOnClickListener(this);
        mSuggestionsStrip.addView(view, new LinearLayout.LayoutParams(
                mEmojiSuggestionWidth, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Nullable
    public InlineSuggestionsRequest createInlineSuggestionsRequest(@Nonnull final Bundle uiExtras) {
        return mInlineSuggestionsStrip.createRequest(uiExtras,
                getToolKeyTintList().getDefaultColor());
    }

    public void setInlineSuggestions(@Nonnull final List<InlineSuggestion> suggestions) {
        mInlineSuggestionsStrip.setSuggestions(suggestions);
        if (isShowingMoreSuggestionPanel()) {
            dismissMoreSuggestionsPanel();
        }
        refreshStripVisibility();
        updateVisibility(mShouldBeVisible, mIsFullscreenMode);
    }

    public void setClipboardSuggestion(@Nullable final ClipboardSuggestion suggestion) {
        mClipboardSuggestion = suggestion;
        mClipboardSuggestionStrip.removeAllViews();
        if (suggestion != null) {
            for (final ClipboardSuggestion.Match match : suggestion.getMatches()) {
                mClipboardSuggestionStrip.addView(
                        createClipboardSuggestionChip(match, suggestion.isSensitive()));
            }
        }
        refreshStripVisibility();
    }

    @Nonnull
    private TextView createClipboardSuggestionChip(@Nonnull final ClipboardSuggestion.Match match,
            final boolean isSensitive) {
        final TextView chip = (TextView)LayoutInflater.from(getContext())
                .inflate(R.layout.clipboard_suggestion_chip, mClipboardSuggestionStrip, false);
        final ColorStateList tint = getToolKeyTintList();
        chip.setTextColor(tint);
        chip.setCompoundDrawableTintList(tint);
        chip.setBackgroundTintList(ColorStateList.valueOf(
                InlineSuggestionsStrip.getChipBackgroundColor(tint.getDefaultColor())));
        chip.setCompoundDrawablesRelativeWithIntrinsicBounds(
                match.getType() == ClipboardSuggestion.Type.CODE
                        ? R.drawable.ic_suggestion_code : R.drawable.ic_suggestion_clipboard,
                0, 0, 0);
        final Resources res = getResources();
        chip.setText(isSensitive ? SENSITIVE_CLIPBOARD_LABEL : match.getText());
        chip.setContentDescription(isSensitive
                ? res.getString(R.string.clipboard_suggestion_sensitive_description)
                : res.getString(R.string.clipboard_suggestion_description, match.getText()));
        chip.setTag(match);
        chip.setOnClickListener(this);
        return chip;
    }

    private boolean shouldShowClipboardSuggestion() {
        return mClipboardSuggestion != null
                && (mSuggestedWords.isEmpty() || mSuggestedWords.isPunctuationSuggestions()
                        || mSuggestedWords.mInputStyle
                                == SuggestedWords.INPUT_STYLE_BEGINNING_OF_SENTENCE_PREDICTION);
    }

    public void setMoreSuggestionsHeight(final int remainingHeight) {
        mLayoutHelper.setMoreSuggestionsHeight(remainingHeight);
    }

    // This method checks if we should show the important notice (checks on permanent storage if
    // it has been shown once already or not, and if in the setup wizard). If applicable, it shows
    // the notice. In all cases, it returns true if it was shown, false otherwise.
    public boolean maybeShowImportantNoticeTitle() {
        // gti.dev: Gboard has no "Suggest contact names" notice. Always show our toolbar.
        return false;
    }

    public void clear() {
        mSuggestionsStrip.removeAllViews();
        removeAllDebugInfoViews();
        refreshStripVisibility();
        dismissMoreSuggestionsPanel();
    }

    private void removeAllDebugInfoViews() {
        // The debug info views may be placed as children views of this {@link SuggestionStripView}.
        for (final View debugInfoView : mDebugInfoViews) {
            final ViewParent parent = debugInfoView.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup)parent).removeView(debugInfoView);
            }
        }
    }

    private final MoreSuggestionsListener mMoreSuggestionsListener = new MoreSuggestionsListener() {
        @Override
        public void onSuggestionSelected(final SuggestedWordInfo wordInfo) {
            mListener.pickSuggestionManually(wordInfo);
            dismissMoreSuggestionsPanel();
        }

        @Override
        public void onCancelInput() {
            dismissMoreSuggestionsPanel();
        }
    };

    private final MoreKeysPanel.Controller mMoreSuggestionsController =
            new MoreKeysPanel.Controller() {
        @Override
        public void onDismissMoreKeysPanel() {
            mMainKeyboardView.onDismissMoreKeysPanel();
        }

        @Override
        public void onShowMoreKeysPanel(final MoreKeysPanel panel) {
            mMainKeyboardView.onShowMoreKeysPanel(panel);
        }

        @Override
        public void onCancelMoreKeysPanel() {
            dismissMoreSuggestionsPanel();
        }
    };

    public boolean isShowingMoreSuggestionPanel() {
        return mMoreSuggestionsView.isShowingInParent();
    }

    public void dismissMoreSuggestionsPanel() {
        mMoreSuggestionsView.dismissMoreKeysPanel();
    }

    @Override
    public boolean onLongClick(final View view) {
        AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(
                Constants.NOT_A_CODE, this);
        return showMoreSuggestions();
    }

    boolean showMoreSuggestions() {
        final Keyboard parentKeyboard = mMainKeyboardView.getKeyboard();
        if (parentKeyboard == null) {
            return false;
        }
        final SuggestionStripLayoutHelper layoutHelper = mLayoutHelper;
        if (mSuggestedWords.size() <= mStartIndexOfMoreSuggestions) {
            return false;
        }
        final int stripWidth = getWidth();
        final View container = mMoreSuggestionsContainer;
        final int maxWidth = stripWidth - container.getPaddingLeft() - container.getPaddingRight();
        final MoreSuggestions.Builder builder = mMoreSuggestionsBuilder;
        builder.layout(mSuggestedWords, mStartIndexOfMoreSuggestions, maxWidth,
                (int)(maxWidth * layoutHelper.mMinMoreSuggestionsWidth),
                layoutHelper.getMaxMoreSuggestionsRow(), parentKeyboard);
        mMoreSuggestionsView.setKeyboard(builder.build());
        container.measure(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);

        final MoreKeysPanel moreKeysPanel = mMoreSuggestionsView;
        final int pointX = stripWidth / 2;
        final int pointY = -layoutHelper.mMoreSuggestionsBottomGap;
        moreKeysPanel.showMoreKeysPanel(this, mMoreSuggestionsController, pointX, pointY,
                mMoreSuggestionsListener);
        mOriginX = mLastX;
        mOriginY = mLastY;
        for (int i = 0; i < mStartIndexOfMoreSuggestions; i++) {
            mWordViews.get(i).setPressed(false);
        }
        return true;
    }

    // Working variables for {@link onInterceptTouchEvent(MotionEvent)} and
    // {@link onTouchEvent(MotionEvent)}.
    private int mLastX;
    private int mLastY;
    private int mOriginX;
    private int mOriginY;
    private final int mMoreSuggestionsModalTolerance;
    private boolean mNeedsToTransformTouchEventToHoverEvent;
    private boolean mIsDispatchingHoverEventToMoreSuggestions;
    private final GestureDetector mMoreSuggestionsSlidingDetector;
    private final GestureDetector.OnGestureListener mMoreSuggestionsSlidingListener =
            new GestureDetector.SimpleOnGestureListener() {
        @Override
        public boolean onScroll(MotionEvent down, MotionEvent me, float deltaX, float deltaY) {
            if (down == null) {
                return false;
            }
            final float dy = me.getY() - down.getY();
            if (deltaY > 0 && dy < 0) {
                return showMoreSuggestions();
            }
            return false;
        }
    };

    @Override
    public boolean onInterceptTouchEvent(final MotionEvent me) {
        if (mStripVisibilityGroup.isShowingImportantNoticeStrip()) {
            return false;
        }
        // Detecting sliding up finger to show {@link MoreSuggestionsView}.
        if (!mMoreSuggestionsView.isShowingInParent()) {
            mLastX = (int)me.getX();
            mLastY = (int)me.getY();
            return mMoreSuggestionsSlidingDetector.onTouchEvent(me);
        }
        if (mMoreSuggestionsView.isInModalMode()) {
            return false;
        }

        final int action = me.getAction();
        final int index = me.getActionIndex();
        final int x = (int)me.getX(index);
        final int y = (int)me.getY(index);
        if (Math.abs(x - mOriginX) >= mMoreSuggestionsModalTolerance
                || mOriginY - y >= mMoreSuggestionsModalTolerance) {
            // Decided to be in the sliding suggestion mode only when the touch point has been moved
            // upward. Further {@link MotionEvent}s will be delivered to
            // {@link #onTouchEvent(MotionEvent)}.
            mNeedsToTransformTouchEventToHoverEvent =
                    AccessibilityUtils.getInstance().isTouchExplorationEnabled();
            mIsDispatchingHoverEventToMoreSuggestions = false;
            return true;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            // Decided to be in the modal input mode.
            mMoreSuggestionsView.setModalMode();
        }
        return false;
    }

    @Override
    public boolean dispatchPopulateAccessibilityEvent(final AccessibilityEvent event) {
        // Don't populate accessibility event with suggested words and voice key.
        return true;
    }

    @Override
    public boolean onTouchEvent(final MotionEvent me) {
        if (!mMoreSuggestionsView.isShowingInParent()) {
            // Ignore any touch event while more suggestions panel hasn't been shown.
            // Detecting sliding up is done at {@link #onInterceptTouchEvent}.
            return true;
        }
        // In the sliding input mode. {@link MotionEvent} should be forwarded to
        // {@link MoreSuggestionsView}.
        final int index = me.getActionIndex();
        final int x = mMoreSuggestionsView.translateX((int)me.getX(index));
        final int y = mMoreSuggestionsView.translateY((int)me.getY(index));
        me.setLocation(x, y);
        if (!mNeedsToTransformTouchEventToHoverEvent) {
            mMoreSuggestionsView.onTouchEvent(me);
            return true;
        }
        // In sliding suggestion mode with accessibility mode on, a touch event should be
        // transformed to a hover event.
        final int width = mMoreSuggestionsView.getWidth();
        final int height = mMoreSuggestionsView.getHeight();
        final boolean onMoreSuggestions = (x >= 0 && x < width && y >= 0 && y < height);
        if (!onMoreSuggestions && !mIsDispatchingHoverEventToMoreSuggestions) {
            // Just drop this touch event because dispatching hover event isn't started yet and
            // the touch event isn't on {@link MoreSuggestionsView}.
            return true;
        }
        final int hoverAction;
        if (onMoreSuggestions && !mIsDispatchingHoverEventToMoreSuggestions) {
            // Transform this touch event to a hover enter event and start dispatching a hover
            // event to {@link MoreSuggestionsView}.
            mIsDispatchingHoverEventToMoreSuggestions = true;
            hoverAction = MotionEvent.ACTION_HOVER_ENTER;
        } else if (me.getActionMasked() == MotionEvent.ACTION_UP) {
            // Transform this touch event to a hover exit event and stop dispatching a hover event
            // after this.
            mIsDispatchingHoverEventToMoreSuggestions = false;
            mNeedsToTransformTouchEventToHoverEvent = false;
            hoverAction = MotionEvent.ACTION_HOVER_EXIT;
        } else {
            // Transform this touch event to a hover move event.
            hoverAction = MotionEvent.ACTION_HOVER_MOVE;
        }
        me.setAction(hoverAction);
        mMoreSuggestionsView.onHoverEvent(me);
        return true;
    }

    @Override
    public void onClick(final View view) {
        AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(
                Constants.CODE_UNSPECIFIED, this);
        if (view == mImportantNoticeStrip) {
            mListener.showImportantNoticeContents();
            return;
        }
        if (view.getTag() instanceof ClipboardSuggestion.Match && mClipboardSuggestion != null) {
            mListener.pickClipboardSuggestion(mClipboardSuggestion,
                    (ClipboardSuggestion.Match) view.getTag());
            return;
        }
        if (view.getTag() instanceof String) {
            mListener.pickEmojiSuggestion((String) view.getTag());
            return;
        }
        if (view == mTranslateKey) {
            // gti.dev: open the Gboard-style translation panel.
            mListener.onCodeInput(Constants.CODE_TRANSLATE,
                    Constants.SUGGESTION_STRIP_COORDINATE, Constants.SUGGESTION_STRIP_COORDINATE,
                    false /* isKeyRepeat */);
            return;
        }
        if (view == mMoreKey) {
            // gti.dev: grid button opens the Gboard-style tools panel.
            mListener.onCodeInput(Constants.CODE_TOOLS,
                    Constants.SUGGESTION_STRIP_COORDINATE, Constants.SUGGESTION_STRIP_COORDINATE,
                    false /* isKeyRepeat */);
            return;
        }
        if (view == mSettingsKey) {
            // gti.dev: gear button opens the keyboard settings.
            mListener.onCodeInput(Constants.CODE_SETTINGS,
                    Constants.SUGGESTION_STRIP_COORDINATE, Constants.SUGGESTION_STRIP_COORDINATE,
                    false /* isKeyRepeat */);
            return;
        }
        if (view == mClipboardKey) {
            mListener.onCodeInput(Constants.CODE_CLIPBOARD_PASTE,
                    Constants.SUGGESTION_STRIP_COORDINATE, Constants.SUGGESTION_STRIP_COORDINATE,
                    false /* isKeyRepeat */);
            return;
        }
        if (view == mVoiceKey || view == mImportantNoticeStrip) {
            // gti.dev: tapping the mic or the "Fale agora" label toggles dictation.
            mListener.onCodeInput(Constants.CODE_SHORTCUT,
                    Constants.SUGGESTION_STRIP_COORDINATE, Constants.SUGGESTION_STRIP_COORDINATE,
                    false /* isKeyRepeat */);
            return;
        }

        final Object tag = view.getTag();
        // {@link Integer} tag is set at
        // {@link SuggestionStripLayoutHelper#setupWordViewsTextAndColor(SuggestedWords,int)} and
        // {@link SuggestionStripLayoutHelper#layoutPunctuationSuggestions(SuggestedWords,ViewGroup}
        if (tag instanceof Integer) {
            final int index = (Integer) tag;
            if (index >= mSuggestedWords.size()) {
                return;
            }
            final SuggestedWordInfo wordInfo = mSuggestedWords.getInfo(index);
            mListener.pickSuggestionManually(wordInfo);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        dismissMoreSuggestionsPanel();
    }

    @Override
    protected void onSizeChanged(final int w, final int h, final int oldw, final int oldh) {
        // Called by the framework when the size is known. Show the important notice if applicable.
        // This may be overriden by showing suggestions later, if applicable.
        if (oldw <= 0 && w > 0) {
            maybeShowImportantNoticeTitle();
        }
    }
}
