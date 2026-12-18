// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** Bounds imported bitmap memory while leaving a useful resolution for a wide bar. */
public final class CandidateBackgroundSizing {
    private CandidateBackgroundSizing() {}
    public static int sampleSize(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid image dimensions");
        int sample = 1;
        while (Math.max(width, height) / sample > 2048 && sample < (1 << 29)) sample *= 2;
        return sample;
    }
}
