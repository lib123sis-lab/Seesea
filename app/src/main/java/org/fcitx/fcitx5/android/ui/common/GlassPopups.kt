// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.R

/** In-app surfaces use the current settings palette, including day/night overrides. */
internal fun GradientDrawable.settingsFill(context: Context, base: Int, sheet: Boolean = false) {
    if (!ThemeManager.glassActive) {
        setStroke(0, android.graphics.Color.TRANSPARENT)
        setColor(base)
        return
    }
    val accent = androidx.core.content.ContextCompat.getColor(context, R.color.settings_accent)
    orientation = GradientDrawable.Orientation.TL_BR
    val opacity = if (sheet) 241 else 211
    colors = intArrayOf(
        ColorUtils.setAlphaComponent(ColorUtils.blendARGB(base, accent, .09f), opacity),
        ColorUtils.setAlphaComponent(base, opacity),
        ColorUtils.setAlphaComponent(ColorUtils.blendARGB(base, accent, .05f), opacity)
    )
    setStroke(context.resources.displayMetrics.density.toInt().coerceAtLeast(1),
        if (ColorUtils.calculateLuminance(base) < .5) 0x36ffffff else 0x79ffffff)
}

// Platform PopupMenu must use the platform attributes, including on API 37.
internal fun glassPopup(context: Context, anchor: View): android.widget.PopupMenu =
    android.widget.PopupMenu(
        if (ThemeManager.glassActive)
            android.view.ContextThemeWrapper(context, R.style.SeeseaGlassMenuOverlay)
        else context, anchor
    )
