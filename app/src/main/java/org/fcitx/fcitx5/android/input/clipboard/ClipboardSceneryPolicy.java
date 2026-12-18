// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard;

/** Small, side-effect-free rules shared by clipboard scenery and its tests. */
final class ClipboardSceneryPolicy {
    private ClipboardSceneryPolicy() {}

    static boolean canAnimate(boolean hostActive, boolean characterTheme, boolean attached,
            boolean shown, boolean windowVisible, boolean sessionActive,
            boolean appAnimation, boolean systemAnimation, boolean powerSave) {
        return hostActive && characterTheme && attached && shown && windowVisible && sessionActive
                && appAnimation && systemAnimation && !powerSave;
    }

    static int headerHeight(int viewportHeight, int desiredHeight, boolean characterTheme) {
        if (!characterTheme || viewportHeight <= 0 || desiredHeight <= 0) return 0;
        return Math.min(desiredHeight, viewportHeight / 4);
    }
}
