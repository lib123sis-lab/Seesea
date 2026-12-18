package org.fcitx.fcitx5.android.data.theme

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

/** Null preserves the view's original system typeface and style exactly. */
enum class KeyboardFontFamily(
    override val stringRes: Int,
    val systemFamily: String? = null,
    val assetName: String? = null,
) : ManagedPreferenceEnum {
    Default(R.string.keyboard_font_default),
    WenKai(R.string.keyboard_font_wenkai, assetName = "fonts/LXGWWenKai-Regular.ttf"),
    NotoSerif(R.string.keyboard_font_noto_serif, assetName = "fonts/NotoSerifCJKsc-Regular.otf"),
    Imported(R.string.keyboard_font_imported),
    Sans(R.string.keyboard_font_sans, "sans-serif"),
    Serif(R.string.keyboard_font_serif, "serif"),
    Monospace(R.string.keyboard_font_monospace, "monospace"),
}
