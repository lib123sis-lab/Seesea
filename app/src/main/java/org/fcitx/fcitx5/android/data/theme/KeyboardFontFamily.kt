package org.fcitx.fcitx5.android.data.theme

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

/** Null preserves the view's original system typeface and style exactly. */
@kotlinx.serialization.Serializable
enum class KeyboardFontFamily(
    override val stringRes: Int,
    val assetName: String? = null,
) : ManagedPreferenceEnum {
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.json.JsonNames("Sans", "Serif", "Monospace")
    Default(R.string.keyboard_font_default),
    WenKai(R.string.keyboard_font_wenkai, assetName = "fonts/LXGWWenKai-Regular.ttf"),
    NotoSerif(R.string.keyboard_font_noto_serif, assetName = "fonts/NotoSerifCJKsc-Regular.otf"),
    Imported(R.string.keyboard_font_imported),
    MiSans(R.string.keyboard_font_mi, "fonts/MiSans-Regular.ttf"),
    HarmonyOS(R.string.keyboard_font_harmony, "fonts/HarmonyOS_SansSC_Regular.ttf"),
}
