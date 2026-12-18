// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** 0 preserves the user's ordinary theme; 1/2 select the configured light/dark theme. */
public final class NightModePolicy {
 private NightModePolicy() {}
 public static int originalScheme(int appearance, boolean followsSystem, boolean systemDark) {
  if(appearance==1 || appearance==2) return appearance;
  return followsSystem ? (systemDark ? 2 : 1) : 0;
 }
 public static int toggle(boolean currentlyDark) { return currentlyDark ? 1 : 2; }
}
