/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2023 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.theme

import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.content.edit
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceCategory
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

class ThemePrefs(sharedPreferences: SharedPreferences) :
    ManagedPreferenceCategory(R.string.theme, sharedPreferences) {

    private fun themePreference(
        @StringRes
        title: Int,
        key: String,
        defaultValue: Theme,
        @StringRes
        summary: Int? = null,
        enableUiOn: (() -> Boolean)? = null
    ): ManagedThemePreference {
        val pref = ManagedThemePreference(sharedPreferences, key, defaultValue)
        val ui = ManagedThemePreferenceUi(title, key, defaultValue, summary, enableUiOn)
        pref.register()
        ui.registerUi()
        return pref
    }

    private val hasExplicitTheme=listOf("normal_mode_theme","light_mode_theme","dark_mode_theme","follow_system_dark_mode").any(sharedPreferences::contains)
    val penguinEnabled=switch(R.string.penguin_theme_enabled,"penguin_theme_enabled",PenguinPolicy.defaultEnabled(hasExplicitTheme),summary=R.string.penguin_theme_enabled_summary).also { p ->
        if(!sharedPreferences.contains(p.key)) sharedPreferences.edit { putBoolean(p.key,PenguinPolicy.defaultEnabled(hasExplicitTheme)) }
    }
    enum class MascotTheme(override val stringRes:Int):ManagedPreferenceEnum {
        Penguin(R.string.mascot_penguin)
    }
    init {
        if (sharedPreferences.getString("mascot_theme", null) in setOf("Fox", "BattleCat")) {
            sharedPreferences.edit { putString("mascot_theme", "Penguin") }
        }
    }
    val mascotTheme=enumList(R.string.mascot_theme,"mascot_theme",MascotTheme.Penguin,enableUiOn={penguinEnabled.getValue()})
    val glassEnabled=switch(R.string.glass_enabled,"glass_enabled",true,summary=R.string.glass_enabled_summary)
    enum class PenguinAppearance(override val stringRes:Int):ManagedPreferenceEnum {
        Auto(R.string.penguin_auto), Light(R.string.penguin_light), Dark(R.string.penguin_dark);

        fun next(): PenguinAppearance = when (this) {
            Auto -> Light
            Light -> Dark
            Dark -> Auto
        }
    }
    val penguinAppearance=enumList(R.string.penguin_appearance,"penguin_appearance",PenguinAppearance.Auto,enableUiOn={penguinEnabled.getValue()})
    // Theme id only. Keep the independent system slots untouched when the
    // toolbar switches the appearance of the theme currently on screen.
    internal val appearanceFamily = ManagedPreference.PString(
        sharedPreferences, "appearance_family", ""
    ).also { it.register() }
    val originalAppearance=enumList(R.string.original_theme_appearance,"original_theme_appearance",PenguinAppearance.Auto,enableUiOn={!penguinEnabled.getValue()})
    val penguinAnimation=switch(R.string.penguin_animation,"penguin_animation",true,
        summary=R.string.penguin_animation_summary,enableUiOn={penguinEnabled.getValue()})
    enum class TapAction(override val stringRes:Int):ManagedPreferenceEnum {
        Random(R.string.mascot_tap_random), Wave(R.string.mascot_tap_wave), Blink(R.string.mascot_tap_blink),
        Think(R.string.mascot_tap_think), Encourage(R.string.mascot_tap_encourage), None(R.string.mascot_tap_none)
    }
    val mascotActions=switch(R.string.mascot_actions,"mascot_actions",true,
        summary=R.string.mascot_actions_summary,enableUiOn={penguinEnabled.getValue()})
    val mascotTapAction=enumList(R.string.mascot_tap_action,"mascot_tap_action",TapAction.Random,
        enableUiOn={penguinEnabled.getValue()})

    val keyBorder = switch(R.string.key_border, "key_border", true)

    val keyBorderStroke = switch(
        R.string.key_border_stroke, "key_border_stroke", false,
        enableUiOn = { keyBorder.getValue() }
    )

    val keyRippleEffect = switch(R.string.key_ripple_effect, "key_ripple_effect", true)

    // Zero follows the theme. Custom colors are opaque ARGB, including black.
    val keyboardFontColor = int(R.string.font_color, "keyboard_font_color", 0, -16777216, 0, visibleUiOn = { false })
    fun fontInk(original: Int): Int = keyboardFontColor.getValue().takeIf { it in -16777216..-1 } ?: original

    val keyboardFontPercent = int(R.string.font_scale_title, "keyboard_font_percent", 100, 85, 115, "%", 1)
    val textScale: Float get() = keyboardFontPercent.getValue().coerceIn(85, 115) / 100f

    val keyboardFontFamily = enumList(
        R.string.keyboard_font_family, "keyboard_font_family", KeyboardFontFamily.Default
    )

    val keyHorizontalMargin: ManagedPreference.PInt
    val keyHorizontalMarginLandscape: ManagedPreference.PInt

    init {
        val (primary, secondary) = twinInt(
            R.string.key_horizontal_margin,
            R.string.portrait,
            "key_horizontal_margin",
            3,
            R.string.landscape,
            "key_horizontal_margin_landscape",
            3,
            0,
            24,
            "dp"
        )
        keyHorizontalMargin = primary
        keyHorizontalMarginLandscape = secondary
    }

    val keyVerticalMargin: ManagedPreference.PInt
    val keyVerticalMarginLandscape: ManagedPreference.PInt

    init {
        val (primary, secondary) = twinInt(
            R.string.key_vertical_margin,
            R.string.portrait,
            "key_vertical_margin",
            7,
            R.string.landscape,
            "key_vertical_margin_landscape",
            4,
            0,
            24,
            "dp"
        )
        keyVerticalMargin = primary
        keyVerticalMarginLandscape = secondary
    }

    val keyRadius = int(R.string.key_radius, "key_radius", 4, 0, 48, "dp")

    val clipboardEntryRadius =
        int(R.string.clipboard_entry_radius, "clipboard_entry_radius", 2, 0, 48, "dp")

    enum class PunctuationPosition(override val stringRes: Int) : ManagedPreferenceEnum {
        None(R.string.punctuation_pos_none),
        Bottom(R.string.punctuation_pos_bottom),
        TopRight(R.string.punctuation_pos_top_right);
    }

    val punctuationPosition = enumList(
        R.string.punctuation_position,
        "punctuation_position",
        PunctuationPosition.Bottom
    )

    enum class NavbarBackground(override val stringRes: Int) : ManagedPreferenceEnum {
        None(R.string.navbar_bkg_none),
        ColorOnly(R.string.navbar_bkg_color_only),
        Full(R.string.navbar_bkg_full);
    }

    val navbarBackground = enumList(
        R.string.navbar_background,
        "navbar_background",
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) NavbarBackground.Full else NavbarBackground.ColorOnly,
        // 35+ forces edge-to-edge, so this legacy switch can never apply; hide it instead of
        // leaving a row that ignores taps.
        visibleUiOn = { Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM }
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            sharedPreferences.edit {
                remove(this@apply.key)
            }
        }
    }

    /**
     * When [followSystemDayNightTheme] is disabled, this theme is used.
     * This is effectively an internal preference which does not need UI.
     */
    val normalModeTheme = ManagedThemePreference(
        sharedPreferences, "normal_mode_theme", ThemeManager.DefaultTheme
    ).also {
        it.register()
    }

    val followSystemDayNightTheme = switch(
        R.string.follow_system_day_night_theme,
        "follow_system_dark_mode",
        true,
        summary = R.string.follow_system_day_night_theme_summary
    )

    val lightModeTheme = themePreference(
        R.string.light_mode_theme,
        "light_mode_theme",
        if (BuildConfig.DEBUG) ThemePreset.MaterialLight else ThemePreset.PixelLight,
        enableUiOn = {
            followSystemDayNightTheme.getValue()
        })

    val darkModeTheme = themePreference(
        R.string.dark_mode_theme,
        "dark_mode_theme",
        if (BuildConfig.DEBUG) ThemePreset.MaterialDark else ThemePreset.PixelDark,
        enableUiOn = {
            followSystemDayNightTheme.getValue()
        })

    val dayNightModePrefNames = setOf(
        penguinEnabled.key,
        penguinAppearance.key,
        originalAppearance.key,
        appearanceFamily.key,
        mascotTheme.key,
        followSystemDayNightTheme.key,
        lightModeTheme.key,
        darkModeTheme.key
    )
}
