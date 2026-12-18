// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme

/**
 * Display label for a theme id.
 *
 * A theme's `name` is a stable id (it is what the preference stores), so every user-facing surface
 * has to translate it instead of printing the id: otherwise English UI leaks Chinese labels for the
 * gradient presets, and Chinese UI shows English ids for the photo presets. This is the single
 * mapping used by the gallery cards and the preview dialog.
 */
object ThemeLabels {
    fun custom(ctx: Context, theme: Theme.Custom): String {
        val index = org.fcitx.fcitx5.android.data.theme.ThemeManager.getAllThemes()
            .filterIsInstance<Theme.Custom>().indexOfFirst { it.name == theme.name }
        return if (index < 0) ctx.getString(R.string.theme_gallery_custom)
        else ctx.getString(R.string.theme_custom_name, index + 1)
    }

    fun of(ctx: Context, theme: Theme): String = when (theme.name) {
        "MonetLight" -> ctx.getString(R.string.theme_gallery_dynamic) + " · " + ctx.getString(R.string.theme_gallery_light)
        "MonetDark" -> ctx.getString(R.string.theme_gallery_dynamic) + " · " + ctx.getString(R.string.theme_gallery_dark)
        "Everest" -> ctx.getString(R.string.theme_scenery_everest)
        "Qiantang" -> ctx.getString(R.string.theme_scenery_qiantang)
        "Putuo" -> ctx.getString(R.string.theme_scenery_putuo)
        "Communards" -> ctx.getString(R.string.theme_landmark_communards)
        "Pantheon" -> ctx.getString(R.string.theme_landmark_pantheon)
        "Academy" -> ctx.getString(R.string.theme_landmark_academy)
        "Jupiter" -> ctx.getString(R.string.theme_scenery_jupiter)
        "Mars" -> ctx.getString(R.string.theme_scenery_mars)
        "Saturn" -> ctx.getString(R.string.theme_scenery_saturn)
        "PeachLight", "PeachDark" -> ctx.getString(R.string.theme_gradient_peach)
        "SaffronLight", "SaffronDark" -> ctx.getString(R.string.theme_gradient_saffron)
        "GroveLight", "GroveDark" -> ctx.getString(R.string.theme_gradient_grove)
        "GlacierLight", "GlacierDark" -> ctx.getString(R.string.theme_gradient_glacier)
        "RoseLight", "RoseDark" -> ctx.getString(R.string.theme_gradient_rose)
        "GraphiteLight", "GraphiteDark" -> ctx.getString(R.string.theme_gradient_graphite)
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
        "Guilin" -> ctx.getString(R.string.theme_scene_guilin)
        "Xinyang" -> ctx.getString(R.string.theme_scene_xinyang)
        "Erhai" -> ctx.getString(R.string.theme_scene_erhai)
        "Seine" -> ctx.getString(R.string.theme_scene_seine)
        "Thames" -> ctx.getString(R.string.theme_scene_thames)
        "Jinhua" -> ctx.getString(R.string.theme_scene_jinhua)
        "Journey" -> ctx.getString(R.string.theme_scene_journey)
        "Haizi" -> ctx.getString(R.string.theme_scene_haizi)
        "Hesse" -> ctx.getString(R.string.theme_scene_hesse)
        "Berlin" -> ctx.getString(R.string.theme_scene_berlin)
        "Paris" -> ctx.getString(R.string.theme_scene_paris)
        "Sun" -> ctx.getString(R.string.theme_scenery_sun)
        "Earth" -> ctx.getString(R.string.theme_scenery_earth)
        "Moon" -> ctx.getString(R.string.theme_scenery_moon)
        "Sanxia" -> ctx.getString(R.string.theme_scenery_sanxia)
        "Nantaihang" -> ctx.getString(R.string.theme_scenery_nantaihang)
        "Hutiaoxia" -> ctx.getString(R.string.theme_scenery_hutiaoxia)
        "Nalanda" -> ctx.getString(R.string.theme_landmark_nalanda)
        "Tengwang" -> ctx.getString(R.string.theme_landmark_tengwang)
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
        "DawnMistLight", "DawnMistDark" -> ctx.getString(R.string.theme_gradient_dawn_mist)
        "AuroraLight", "AuroraDark" -> ctx.getString(R.string.theme_gradient_aurora)
        "LagoonLight", "LagoonDark" -> ctx.getString(R.string.theme_gradient_lagoon)
        // Character themes keep the Chinese family name; custom themes keep their own name.
        else -> theme.name.substringBefore('·')
    }
}
