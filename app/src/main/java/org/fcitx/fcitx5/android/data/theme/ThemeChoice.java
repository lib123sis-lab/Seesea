// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** Two UI choices with legacy family indices backed by the existing enabled/mascot/appearance preferences. */
public final class ThemeChoice {
    private ThemeChoice() {}
    public static int selected(boolean enabled, String mascot) {
        return enabled ? 1 : 3;
    }
    public static State choose(int index, String savedMascot, String savedAppearance) {
        if (index < 0 || index > 3) throw new IllegalArgumentException("Unknown theme family");
        return new State(index != 3, "Penguin", savedAppearance);
    }
    public static final class State {
        public final boolean enabled;
        public final String mascot;
        public final String appearance;
        private State(boolean enabled, String mascot, String appearance) {
            this.enabled = enabled; this.mascot = mascot; this.appearance = appearance;
        }
    }
}
