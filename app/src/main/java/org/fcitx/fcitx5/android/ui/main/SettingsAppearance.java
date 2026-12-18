/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main;

/** Settings follows the same explicit appearance preference as the keyboard. */
public final class SettingsAppearance {
    private SettingsAppearance() {}
    public static String mode(boolean character, String characterAppearance, String originalAppearance) {
        if(character) return characterAppearance;
        if("Light".equals(originalAppearance) || "Dark".equals(originalAppearance)) return originalAppearance;
        return "System";
    }
    public static boolean dark(String appearance, boolean systemDark, boolean powerSaver) {
        if ("System".equals(appearance)) return systemDark;
        if ("Light".equals(appearance)) return false;
        if ("Dark".equals(appearance)) return true;
        return systemDark || powerSaver;
    }
}
