// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme

/**
 * Display label for a theme id.
 *
 * A theme's `name` is a stable id (it is what the preference stores), so every user-facing surface
 * uses the same labels for the gallery cards and the preview dialog.
 */
object ThemeLabels {
    fun custom(ctx: Context, theme: Theme.Custom, position: Int? = null): String {
        theme.displayName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val index = position ?: org.fcitx.fcitx5.android.data.theme.ThemeManager.getAllThemes()
            .filterIsInstance<Theme.Custom>().indexOfFirst { it.name == theme.name }
        return if (index < 0) ctx.getString(R.string.theme_gallery_custom)
        else ctx.getString(R.string.theme_custom_name, index + 1)
    }

    fun of(ctx: Context, theme: Theme): String = if (theme is Theme.Custom) custom(ctx, theme) else when (theme.name) {
        "MonetLight" -> ctx.getString(R.string.theme_gallery_dynamic) + " · " + ctx.getString(R.string.theme_gallery_light)
        "MonetDark" -> ctx.getString(R.string.theme_gallery_dynamic) + " · " + ctx.getString(R.string.theme_gallery_dark)
        "Everest" -> ctx.getString(R.string.theme_scenery_everest)
        "Putuo" -> ctx.getString(R.string.theme_scenery_putuo)
        "Communards" -> ctx.getString(R.string.theme_landmark_communards)
        "Academy" -> ctx.getString(R.string.theme_landmark_academy)
        "Jupiter" -> ctx.getString(R.string.theme_scenery_jupiter)
        "Mars" -> ctx.getString(R.string.theme_scenery_mars)
        "Saturn" -> ctx.getString(R.string.theme_scenery_saturn)
        "Mercury" -> ctx.getString(R.string.theme_scenery_mercury)
        "Venus" -> ctx.getString(R.string.theme_scenery_venus)
        "Uranus" -> ctx.getString(R.string.theme_scenery_uranus)
        "Neptune" -> ctx.getString(R.string.theme_scenery_neptune)
        "Pluto" -> ctx.getString(R.string.theme_scenery_pluto)
        "Halley" -> ctx.getString(R.string.theme_scenery_halley)
        "Aries" -> ctx.getString(R.string.theme_scenery_aries)
        "Taurus" -> ctx.getString(R.string.theme_scenery_taurus)
        "Gemini" -> ctx.getString(R.string.theme_scenery_gemini)
        "Cancer" -> ctx.getString(R.string.theme_scenery_cancer)
        "Leo" -> ctx.getString(R.string.theme_scenery_leo)
        "Virgo" -> ctx.getString(R.string.theme_scenery_virgo)
        "Libra" -> ctx.getString(R.string.theme_scenery_libra)
        "Scorpius" -> ctx.getString(R.string.theme_scenery_scorpius)
        "Sagittarius" -> ctx.getString(R.string.theme_scenery_sagittarius)
        "Capricornus" -> ctx.getString(R.string.theme_scenery_capricornus)
        "Aquarius" -> ctx.getString(R.string.theme_scenery_aquarius)
        "Pisces" -> ctx.getString(R.string.theme_scenery_pisces)
        "Hangzhou" -> ctx.getString(R.string.theme_scene_hangzhou)
        "Xinyang" -> ctx.getString(R.string.theme_scene_xinyang)
        "Seine" -> ctx.getString(R.string.theme_scene_seine)
        "Thames" -> ctx.getString(R.string.theme_scene_thames)
        "Hesse" -> ctx.getString(R.string.theme_scene_hesse)
        "Berlin" -> ctx.getString(R.string.theme_scene_berlin)
        "Sun" -> ctx.getString(R.string.theme_scenery_sun)
        "Earth" -> ctx.getString(R.string.theme_scenery_earth)
        "Moon" -> ctx.getString(R.string.theme_scenery_moon)
        "Nalanda" -> ctx.getString(R.string.theme_landmark_nalanda)
        "Louvre" -> ctx.getString(R.string.theme_landmark_louvre)
        "MaterialLight" -> ctx.getString(R.string.theme_preset_material_light)
        "MaterialDark" -> ctx.getString(R.string.theme_preset_material_dark)
        "PixelLight" -> ctx.getString(R.string.theme_preset_pixel_light)
        "PixelDark" -> ctx.getString(R.string.theme_preset_pixel_dark)
        "NordLight" -> ctx.getString(R.string.theme_preset_nord_light)
        "NordDark" -> ctx.getString(R.string.theme_preset_nord_dark)
        "DeepBlue" -> ctx.getString(R.string.theme_preset_deep_blue)
        "Monokai" -> ctx.getString(R.string.theme_preset_monokai)
        "AMOLEDBlack" -> ctx.getString(R.string.theme_preset_amoled_black)
        else -> theme.name.substringBefore('·')
    }
}
