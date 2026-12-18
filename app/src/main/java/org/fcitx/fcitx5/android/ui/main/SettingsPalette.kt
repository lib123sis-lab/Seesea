// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.app.Activity
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.ColorResourcesOverride
import com.google.android.material.color.MaterialColors
import com.google.android.material.R.attr as MaterialAttr
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.design.IcePalette

/** Scope resource replacement to the settings activity. Never tint the IME or the host app. */
internal data class SettingsPalette(val name: String, val accent: Int, val surface: Int, val soft: Int) {
    companion object {
        fun menuAccent(context: android.content.Context): Int {
            val theme = org.fcitx.fcitx5.android.data.theme.ThemeManager.activeTheme
            val night = context.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val palette = resolve(theme, night)
            val primary = if (android.os.Build.VERSION.SDK_INT >= 30)
                MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, palette.accent)
            else palette.accent
            return palette.menuTone(primary, context.getColor(R.color.settings_header))
        }

        fun resolve(theme: Theme, dark: Boolean): SettingsPalette {
            val base = if (dark) IcePalette.dark else IcePalette.light
            val seed = ColorUtils.setAlphaComponent(theme.accentKeyBackgroundColor, 255)
            val surface = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(base.base, seed, if (dark) .09f else .055f), 255)
            val ink = if (dark) Color.WHITE else Color.BLACK
            // Keep labels legible even for pastel or custom photographic themes.
            var accent = seed
            for (step in 1..20) {
                if (ColorUtils.calculateContrast(accent, surface) >= 4.5) break
                accent = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(seed, ink, step / 20f), 255)
            }
            return SettingsPalette(theme.name, accent, surface, ColorUtils.blendARGB(surface, accent, .16f))
        }
    }

    /** One accent for every menu icon, including themes with pale accent keys. */
    internal fun menuTone(primary: Int, card: Int): Int {
        val ink = if (ColorUtils.calculateLuminance(card) > .179) Color.BLACK else Color.WHITE
        for (step in 0..20) {
            val color = ColorUtils.blendARGB(primary, ink, step / 20f)
            if (ColorUtils.calculateContrast(color, card) >= 4.5) return color
        }
        return ink
    }

    @Suppress("RestrictedApi")
    fun applyTo(activity: Activity, characterStyle: Int) {
        // Character styles already define matched day/night colors. Mirror those exact values
        // into legacy @color references so they agree with views using Material attributes.
        fun role(attr: Int, fallback: Int) = if (characterStyle == 0) fallback
            else MaterialColors.getColor(activity, attr, fallback)
        val primary = role(androidx.appcompat.R.attr.colorPrimary, accent)
        val card = role(MaterialAttr.colorSurfaceContainer, activity.getColor(R.color.settings_header))
        val colors = mapOf(
            R.color.settings_background to role(MaterialAttr.colorSurface, surface),
            R.color.settings_header to card,
            R.color.settings_accent to primary,
            R.color.settings_accent_soft to role(MaterialAttr.colorPrimaryContainer, soft),
            R.color.settings_text to role(MaterialAttr.colorOnSurface, activity.getColor(R.color.settings_text)),
            R.color.settings_secondary to role(MaterialAttr.colorOnSurfaceVariant, activity.getColor(R.color.settings_secondary)),
            R.color.settings_outline to role(MaterialAttr.colorOutlineVariant, activity.getColor(R.color.settings_outline)),
        )
        val original = activity.resources.newTheme().apply { setTo(activity.theme) }
        if (ColorResourcesOverride.getInstance()?.applyIfPossible(activity, colors) == true) {
            activity.theme.setTo(original)
            activity.theme.applyStyle(R.style.Theme_FcitxSettingsTheme, true)
            // Material installs its own overlay. Restore our resource bindings afterwards.
            activity.theme.applyStyle(R.style.ThemeOverlay_Fcitx_SettingsPalette, true)
            if (characterStyle != 0) activity.theme.applyStyle(characterStyle, true)
        }
    }
}
