// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** A keyboard backdrop never samples the host app or foreground keys. */
public final class KeyboardBackdropPolicy {
    private KeyboardBackdropPolicy() {}
    public static boolean active(int sdk, boolean glass, boolean session, boolean attached,
                                 boolean shown, boolean windowVisible, boolean hardware) {
        return sdk >= 31 && glass && session && attached && shown && windowVisible && hardware;
    }
    /** Expose more backdrop only where every keyboard key surface is opaque and bordered. */
    public static int surfaceAlpha(boolean direct, boolean bordered, int normal, int alternative, int accent) {
        return direct && bordered && normal == 255 && alternative == 255 && accent == 255 ? 192 : 232;
    }
}
