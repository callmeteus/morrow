/*
 * gti.dev: coordinate frame of the swipe decoder.
 */
package com.android.inputmethod.latin;

/**
 * The box around the letter keys. The model was trained with x and y in 0..1 of this box, so key
 * centres and finger points must both use it, not the whole keyboard with its space bar row.
 */
public final class SwipeLetterArea {
    private final float mLeft;
    private final float mTop;
    private final float mWidth;
    private final float mHeight;

    /**
     * Creates the box from its edges in keyboard pixels.
     *
     * @param left Left edge of the leftmost letter key
     * @param top Top edge of the first letter row
     * @param right Right edge of the rightmost letter key
     * @param bottom Bottom edge of the last letter row
     */
    public SwipeLetterArea(final float left, final float top, final float right,
            final float bottom) {
        mLeft = left;
        mTop = top;
        mWidth = Math.max(1f, right - left);
        mHeight = Math.max(1f, bottom - top);
    }

    /**
     * Converts a horizontal pixel position.
     *
     * @param px Position in keyboard pixels
     * @return Position in 0..1 of the box; outside that range when the finger left the letters
     */
    public float x(final float px) {
        return (px - mLeft) / mWidth;
    }

    /**
     * Converts a vertical pixel position.
     *
     * @param px Position in keyboard pixels
     * @return Position in 0..1 of the box; outside that range when the finger left the letters
     */
    public float y(final float px) {
        return (px - mTop) / mHeight;
    }

    /**
     * Converts a horizontal length.
     *
     * @param px Length in pixels
     * @return Fraction of the box width
     */
    public float width(final float px) {
        return px / mWidth;
    }

    /**
     * Converts a vertical length.
     *
     * @param px Length in pixels
     * @return Fraction of the box height
     */
    public float height(final float px) {
        return px / mHeight;
    }

    /**
     * Shape of the box, needed by the decoder to measure real distances.
     *
     * @return Height divided by width
     */
    public float aspect() {
        return mHeight / mWidth;
    }
}
