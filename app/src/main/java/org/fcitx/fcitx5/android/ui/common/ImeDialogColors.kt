// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.SettingsPalette

/** Resolve at gesture time, even if the IME context outlives a theme change. */
internal class ImeDialogColors private constructor(palette: SettingsPalette, dark: Boolean) {
    // Fills can use the exact swatch. Standalone labels must contrast against the dialog surface.
    val selectedFill = palette.primaryColor ?: palette.accent
    val accent = palette.primaryColor?.let { palette.menuTone(it, palette.surface) } ?: palette.accent
    val soft = palette.soft
    private val surface = palette.surface
    val ink = if (dark) Color.WHITE else Color.BLACK
    val secondary = ColorUtils.blendARGB(surface, ink, .78f)
    val onAccent = if (ColorUtils.calculateContrast(Color.WHITE, selectedFill) >= 4.5) Color.WHITE else Color.BLACK

    fun choiceColors(normal: Int = ink) = android.content.res.ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(ColorUtils.blendARGB(surface, ink, .55f), accent, normal)
    )

    fun background(context: Context) = GradientDrawable().apply {
        cornerRadius = context.resources.displayMetrics.density * 28f
        setColor(surface)
    }

    fun label(text: CharSequence, color: Int = ink) = SpannableString(text).apply {
        setSpan(ForegroundColorSpan(color), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    companion object {
        fun current(): ImeDialogColors {
            val theme = ThemeManager.activeTheme
            return ImeDialogColors(SettingsPalette.resolve(theme, theme.isDark), theme.isDark)
        }
    }
}
