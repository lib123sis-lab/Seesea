// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar;

/** Eligibility and parent-window geometry for an optional system blur surface. */
final class SystemCandidateBlurPolicy {
    private SystemCandidateBlurPolicy() {}
    static boolean allowed(int sdk, boolean enabled, boolean glass,
                           boolean attached, boolean shown, boolean hardware, boolean interactive,
                           boolean locked, boolean powerSave, boolean session, boolean connected,
                           boolean systemBlur) {
        return sdk >= 31 && enabled && glass && attached && shown && hardware &&
            interactive && !locked && !powerSave && session && connected && systemBlur;
    }
    static boolean inside(int parentWidth, int parentHeight, int x, int y, int width, int height) {
        return parentWidth > 0 && parentHeight > 0 && x >= 0 && y >= 0 && width > 0 && height > 0 &&
            (long) x + width <= parentWidth && (long) y + height <= parentHeight;
    }
    static boolean retryDue(long now, long retryAfter) {
        return now >= retryAfter;
    }
}
