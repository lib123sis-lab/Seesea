package org.fcitx.fcitx5.android.input.calculator;
/** Java facade for the actual top-level preset; avoids Kotlin test-module metadata lookup. */
public final class PopupPresetTestAccess {
 public static String[] keys(String label) {
  return org.fcitx.fcitx5.android.input.popup.PopupPresetKt.getPopupPreset().get(label);
 }
}
