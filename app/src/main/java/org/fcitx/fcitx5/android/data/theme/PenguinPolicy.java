// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;
public final class PenguinPolicy {
 private PenguinPolicy() {}
 public static boolean dark(int mode, boolean dark, boolean saver) { return mode==2 || (mode!=1 && (dark||saver)); }
 public static boolean animate(boolean visible,boolean active,boolean enabled,boolean saver,boolean system,boolean theme) { return visible&&active&&enabled&&!saver&&system&&theme; }
 public static boolean defaultEnabled(boolean explicit) { return !explicit; }
}
