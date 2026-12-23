/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme;
/** Glass styling and motion respect the user's settings and power mode. */
public final class GlassPolicy {
 private GlassPolicy() {}
 public static boolean active(boolean enabled, boolean powerSaver, int sdk) {
  return enabled && !powerSaver && sdk >= 31;
 }
 /** Panels over the shared glass or a direct-input photo need no second fill. */
 public static boolean useSharedBackdrop(boolean glass, boolean directInput, boolean separateDeck) {
  return glass || (directInput && separateDeck);
 }
 public static boolean motionActive(boolean glassActive, boolean animationsEnabled, boolean visible) {
  return glassActive && animationsEnabled && visible;
 }
 public static boolean dialogBlurActive(boolean glassActive, boolean systemBlurEnabled) {
  return glassActive && systemBlurEnabled;
 }
 public static boolean dialogBlurActive(boolean glassActive, boolean systemBlurEnabled, boolean attached) {
  return attached && dialogBlurActive(glassActive, systemBlurEnabled);
 }
}
