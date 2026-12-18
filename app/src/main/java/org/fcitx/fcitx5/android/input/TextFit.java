// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input;

/** Scale down only when a text surface is too narrow or too short. */
final class TextFit {
    private TextFit() {}
    static float proportional(float width, float height, float availableWidth, float availableHeight) {
        if (Float.isNaN(width) || Float.isInfinite(width) || Float.isNaN(height) || Float.isInfinite(height) ||
                Float.isNaN(availableWidth) || Float.isInfinite(availableWidth) ||
                Float.isNaN(availableHeight) || Float.isInfinite(availableHeight)) return 0f;
        float x = width > 0f ? Math.max(0f, availableWidth) / width : 1f;
        float y = height > 0f ? Math.max(0f, availableHeight) / height : 1f;
        return Math.min(1f, Math.min(x, y));
    }
}
