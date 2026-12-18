// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard;

/** Pure geometry for keyboard touch routing (including resized IME windows). */
public final class KeyboardHitTest {
    private KeyboardHitTest() {}

    /** Return a zero-based row, or -1 before measurement or outside the keyboard. */
    public static int rowAt(float localY, int heightPx, int rows) {
        if (!Float.isFinite(localY) || localY < 0f || heightPx <= 0 || rows <= 0 || localY >= heightPx) {
            return -1;
        }
        // Perform multiplication in double: large screen coordinates must not overflow int.
        final int row = (int) Math.floor((double) localY * rows / heightPx);
        return row >= 0 && row < rows ? row : -1;
    }
}
