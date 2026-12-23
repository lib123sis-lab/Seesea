// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.app.Activity
import android.content.Context
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.ColorResourcesOverride
import com.google.android.material.color.MaterialColors
import com.google.android.material.R.attr as MaterialAttr
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.design.IcePalette

/** Override only settings and dialog resources. Never tint the host app. */
internal data class SettingsPalette(val name: String, val accent: Int, val surface: Int, val soft: Int) {
    companion object {
        fun menuAccent(context: android.content.Context): Int {
            val theme = org.fcitx.fcitx5.android.data.theme.ThemeManager.activeTheme
            val night = context.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val palette = resolve(theme, night, isTablet(context))
            val primary = if (android.os.Build.VERSION.SDK_INT >= 30)
                MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, palette.accent)
            else palette.accent
            return palette.menuTone(primary, context.getColor(R.color.settings_header))
        }

        fun isTablet(context: android.content.Context) = context.resources.configuration.let {
            it.screenWidthDp >= 600 && it.screenHeightDp >= 540
        }

        fun resolve(theme: Theme, dark: Boolean, tablet: Boolean = false): SettingsPalette {
            val base = if (dark) IcePalette.dark else IcePalette.light
            val seed = ColorUtils.setAlphaComponent(theme.accentKeyBackgroundColor, 255)
            val tone = if (tablet) ColorUtils.blendARGB(
                ColorUtils.setAlphaComponent(theme.backgroundColor, 255), seed, .40f) else seed
            val surface = if (tablet && theme.name == "AMOLEDBlack" && dark) Color.BLACK else
                ColorUtils.setAlphaComponent(ColorUtils.blendARGB(base.base, tone,
                    if (tablet) (if (dark) .19f else .125f) else if (dark) .09f else .055f), 255)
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

    private fun resourceColors(context: Context, characterStyle: Int): Map<Int, Int> {
        // Character styles already define matched day/night colors. Mirror those exact values
        // into legacy @color references so they agree with views using Material attributes.
        fun role(attr: Int, fallback: Int) = if (characterStyle == 0) fallback
            else MaterialColors.getColor(context, attr, fallback)
        val page = role(MaterialAttr.colorSurface, surface)
        val tablet = isTablet(context) && characterStyle == 0
        val cardBase = context.getColor(R.color.settings_header)
        val card = role(MaterialAttr.colorSurfaceContainer,
            ColorUtils.blendARGB(cardBase, surface, if (tablet) .30f else .18f))
        // A light card and page need not have the same luminance. A color
        // passing on the page may still fail on the actual preference row.
        val primary = role(androidx.appcompat.R.attr.colorPrimary, menuTone(accent, card))
        fun text(attr: Int, res: Int, strength: Float): Int {
            val original = role(attr, context.getColor(res))
            val candidate = if (characterStyle != 0) original else
                ColorUtils.blendARGB(original, primary, if (tablet) strength else strength * .6f)
            return if (ColorUtils.calculateContrast(candidate, card) >= 4.5 &&
                ColorUtils.calculateContrast(candidate, page) >= 4.5) candidate
            else menuTone(menuTone(candidate, card), page)
        }
        return mapOf(
            R.color.settings_background to page,
            R.color.settings_header to card,
            R.color.settings_accent to primary,
            R.color.settings_accent_soft to role(MaterialAttr.colorPrimaryContainer, soft),
            R.color.settings_text to text(MaterialAttr.colorOnSurface, R.color.settings_text, .12f),
            R.color.settings_secondary to text(MaterialAttr.colorOnSurfaceVariant, R.color.settings_secondary, .18f),
            R.color.settings_outline to role(MaterialAttr.colorOutlineVariant,
                ColorUtils.blendARGB(card, primary, if (tablet) .24f else .20f)),
        )
    }

    private fun restoreBindings(context: Context, characterStyle: Int = 0) {
        context.theme.applyStyle(R.style.Theme_FcitxSettingsTheme, true)
        context.theme.applyStyle(R.style.ThemeOverlay_Fcitx_SettingsPalette, true)
        if (characterStyle != 0) context.theme.applyStyle(characterStyle, true)
    }

    @Suppress("RestrictedApi")
    fun wrapDialog(context: Context): Context {
        val override = ColorResourcesOverride.getInstance() ?: return context
        val wrapped = override.wrapContextIfPossible(context, resourceColors(context, 0))
        if (wrapped !== context) restoreBindings(wrapped)
        return wrapped
    }

    @Suppress("RestrictedApi")
    fun applyTo(activity: Activity, characterStyle: Int) {
        val colors = resourceColors(activity, characterStyle)
        val original = activity.resources.newTheme().apply { setTo(activity.theme) }
        if (ColorResourcesOverride.getInstance()?.applyIfPossible(activity, colors) == true) {
            activity.theme.setTo(original)
            restoreBindings(activity, characterStyle)
        }
    }
}
