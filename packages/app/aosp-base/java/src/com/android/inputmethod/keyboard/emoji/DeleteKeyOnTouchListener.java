/*
 * Copyright (C) 2013 The Android Open Source Project
 * Copyright (C) 2023-2025 The LineageOS Project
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

package com.android.inputmethod.keyboard.emoji;

import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import com.android.inputmethod.keyboard.KeyboardActionListener;
import com.android.inputmethod.latin.common.Constants;

/**
 * Deletes on touch and keeps deleting while the finger stays on the key. Shared by the emoji and
 * GIF panels.
 */
public final class DeleteKeyOnTouchListener implements View.OnTouchListener {
    private static final int INITIAL_DELAY = 400;
    private static final int REPEAT_DELAY = 100;

    private KeyboardActionListener mKeyboardActionListener =
            KeyboardActionListener.EMPTY_LISTENER;

    private final Handler mRepeatHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRepeatRunnable = new Runnable() {
        @Override
        public void run() {
            mRepeatHandler.postDelayed(this, REPEAT_DELAY);
            onClick();
        }
    };

    public void setKeyboardActionListener(final KeyboardActionListener listener) {
        mKeyboardActionListener = listener;
    }

    @Override
    public boolean onTouch(final View v, final MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mRepeatHandler.removeCallbacks(mRepeatRunnable);
                mRepeatHandler.postDelayed(mRepeatRunnable, INITIAL_DELAY);
                v.setPressed(true /* pressed */);
                onClick();
                return true;
            case MotionEvent.ACTION_MOVE:
                final float x = event.getX();
                final float y = event.getY();
                if (x < 0.0f || v.getWidth() < x || y < 0.0f || v.getHeight() < y) {
                    // Stop generating key events once the finger moves away from the view area.
                    mRepeatHandler.removeCallbacks(mRepeatRunnable);
                    onTouchCanceled(v);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                mRepeatHandler.removeCallbacks(mRepeatRunnable);
                v.setPressed(false /* pressed */);
                return true;
        }
        return false;
    }

    private void onTouchCanceled(final View v) {
        v.setPressed(false /* pressed */);
    }

    private void onClick() {
        mKeyboardActionListener.onPressKey(Constants.CODE_DELETE,
                0 /* repeatCount */, true /* isSinglePointer */);
        mKeyboardActionListener.onCodeInput(Constants.CODE_DELETE,
                Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false /* isKeyRepeat */);
        mKeyboardActionListener.onReleaseKey(Constants.CODE_DELETE, false /* withSliding */);
    }
}
