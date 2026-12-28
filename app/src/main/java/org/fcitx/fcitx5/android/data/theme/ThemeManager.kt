/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.GradientDrawable
import android.os.PowerManager
import androidx.core.content.ContextCompat
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import java.io.File
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.theme.ThemeManager.activeTheme
import org.fcitx.fcitx5.android.utils.UiTiming
import org.fcitx.fcitx5.android.utils.WeakHashSet
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.isDarkMode

object ThemeManager {

    fun interface OnThemeChangeListener {
        fun onThemeChange(theme: Theme)
    }

    /**
     * Light and dark gradient presets (PDF §17, 浅色渐层 / 深色渐层).
     *
     * They are plain [Theme.Builtin]s, named under the same rule as the solid presets and paired by
     * the `·浅色` / `·深色` suffix, so [org.fcitx.fcitx5.android.ui.main.settings.theme.ThemePreviewDialog]
     * can switch between the two variants. The window gradient lives in [Theme.Builtin.gradientColors];
     * every renderer (real keyboard window, gallery thumbnail) goes through
     * [Theme.Builtin.backgroundDrawable], so the thumbnail cannot drift from the applied keyboard.
     */
    val GradientThemes = listOf(
        // Two colours per theme, deliberately far apart in value *and* saturation: the 70% keycaps
        // let the window gradient read through, and the second stop is dark/saturated enough that
        // the top→bottom transition survives the 70% white (light) / 70% ink (dark) keycap overlay.
        gradientTheme(
            name = "DawnMistLight", isDark = false,
            top = 0xfff0e2fa, bottom = 0xffc3c9f6, bar = 0xfff0e2fa,
            keyBackground = 0xb3ffffff, keyText = 0xff2a2340,
            altKeyBackground = 0x99ffffff, altKeyText = 0xff4a3d6b,
            accent = 0xcc7a5cf0, onAccent = 0xff150a3a,
            spaceBar = 0xccffffff, popup = 0xfff2e6fb, shadow = 0x33000000
        ),
        gradientTheme(
            name = "DawnMistDark", isDark = true,
            top = 0xff3a2a52, bottom = 0xff16203a, bar = 0xff3a2a52,
            keyBackground = 0xb31e2230, keyText = 0xfff2ecff,
            altKeyBackground = 0x991e2230, altKeyText = 0xffd3c4ef,
            accent = 0xcc7a5cf0, onAccent = 0xff0d0626,
            spaceBar = 0xcc1e2230, popup = 0xff3d2d56, shadow = 0x66000000
        ),
        gradientTheme(
            name = "AuroraLight", isDark = false,
            top = 0xffd9f7e1, bottom = 0xffa8e3f6, bar = 0xffd9f7e1,
            keyBackground = 0xb3ffffff, keyText = 0xff0f2b33,
            altKeyBackground = 0x99ffffff, altKeyText = 0xff27505a,
            accent = 0xcc1fa88f, onAccent = 0xff02241f,
            spaceBar = 0xccffffff, popup = 0xffe0faf0, shadow = 0x33000000
        ),
        gradientTheme(
            name = "AuroraDark", isDark = true,
            top = 0xff14453a, bottom = 0xff0c2233, bar = 0xff14453a,
            keyBackground = 0xb31e2230, keyText = 0xffe6fff4,
            altKeyBackground = 0x991e2230, altKeyText = 0xffbfe3d6,
            accent = 0xcc1fa88f, onAccent = 0xff02241f,
            spaceBar = 0xcc1e2230, popup = 0xff174a3e, shadow = 0x66000000
        ),
        gradientTheme(
            name = "LagoonLight", isDark = false,
            top = 0xffcbefe4, bottom = 0xff8fd8f2, bar = 0xffcbefe4,
            keyBackground = 0xb3ffffff, keyText = 0xff103035,
            altKeyBackground = 0x99ffffff, altKeyText = 0xff1f4a52,
            accent = 0xcc1f8fa8, onAccent = 0xff02242b,
            spaceBar = 0xccffffff, popup = 0xffd8f5ec, shadow = 0x33000000
        ),
        gradientTheme(
            name = "LagoonDark", isDark = true,
            top = 0xff0f3a36, bottom = 0xff0b2336, bar = 0xff0f3a36,
            keyBackground = 0xb31e2230, keyText = 0xffe4fff8,
            altKeyBackground = 0x991e2230, altKeyText = 0xffb9e4dd,
            accent = 0xcc1f8fa8, onAccent = 0xff02242b,
            spaceBar = 0xcc1e2230, popup = 0xff123f3b, shadow = 0x66000000
        )
    ) + listOf(
        gradientPair("Peach", 0xfffff1da, 0xffffad9e, 0xff703b3a, 0xff391f32, 0xffa24136, 0xffffb5a4),
        gradientPair("Saffron", 0xfffff9d6, 0xfff5c066, 0xff584227, 0xff302118, 0xff82520a, 0xfffcca72),
        gradientPair("Grove", 0xffeef8cc, 0xff93c4a1, 0xff354820, 0xff0b302a, 0xff276341, 0xffa6db93),
        gradientPair("Glacier", 0xffe2f5ff, 0xff9fb8f7, 0xff21477a, 0xff151b36, 0xff2f529c, 0xffacc9ff),
        gradientPair("Rose", 0xffffe7f1, 0xffecabd3, 0xff692549, 0xff2b193c, 0xff98315e, 0xffffadd4),
        gradientPair("Graphite", 0xfff0f3f1, 0xffa4afbd, 0xff444d58, 0xff16191d, 0xff414f5e, 0xffcad6e4),
    ).flatten()

    private fun gradientPair(
        id: String, lightTop: Long, lightBottom: Long, darkTop: Long, darkBottom: Long,
        lightAccent: Long, darkAccent: Long
    ) = listOf(
        gradientTheme(
            id + "Light", false, lightTop, lightBottom, lightTop,
            0xb3ffffff, darkBottom, 0x99ffffff, darkTop,
            lightAccent, 0xffffffff, 0xccffffff, lightTop, 0x33000000
        ),
        gradientTheme(
            id + "Dark", true, darkTop, darkBottom, darkTop,
            0xb3181b24, lightTop, 0x99181b24, lightTop,
            darkAccent, darkBottom, 0xcc181b24, darkTop, 0x66000000
        )
    )

    private fun gradientTheme(
        name: String,
        isDark: Boolean,
        top: Number,
        bottom: Number,
        bar: Number,
        keyBackground: Number,
        keyText: Number,
        altKeyBackground: Number,
        altKeyText: Number,
        accent: Number,
        onAccent: Number,
        spaceBar: Number,
        popup: Number,
        shadow: Number,
        orientation: Int = GradientDrawable.Orientation.TOP_BOTTOM.ordinal
    ) = Theme.Builtin(
        name = name,
        isDark = isDark,
        backgroundColor = top,
        barColor = bar,
        keyboardColor = top,
        keyBackgroundColor = keyBackground,
        keyTextColor = keyText,
        candidateTextColor = keyText,
        candidateLabelColor = keyText,
        candidateCommentColor = altKeyText,
        altKeyBackgroundColor = altKeyBackground,
        altKeyTextColor = altKeyText,
        accentKeyBackgroundColor = accent,
        accentKeyTextColor = onAccent,
        keyPressHighlightColor = if (isDark) 0x33ffffff else 0x1f000000,
        keyShadowColor = shadow,
        popupBackgroundColor = popup,
        popupTextColor = keyText,
        spaceBarColor = spaceBar,
        dividerColor = if (isDark) 0x1fffffff else 0x1f000000,
        clipboardEntryColor = keyBackground,
        genericActiveBackgroundColor = accent,
        genericActiveForegroundColor = onAccent,
        gradientColors = listOf(top.toInt(), bottom.toInt()),
        gradientOrientation = orientation
    )

    private fun spaceTheme(name: String, base: Long, accent: Long): Theme.Builtin {
        val extension = if (name == "Aquarius") "png" else "jpg"
        return sceneryTheme(name, "theme/scenery/${name.lowercase()}.$extension",
            base, 0x99ffffff, 0xff181b22, accent, 0xaaffffff, isDark = true)
    }

    val SolarThemes = listOf(
        sceneryTheme(
            name = "Earth", asset = "theme/scenery/earth.jpg", isDark = true,
            base = 0xff21436a, keyBackground = 0x99e0f2ff, keyText = 0xff0b2238,
            accent = 0xff255898, spaceBar = 0x99e0f2ff
        ),
        sceneryTheme(
            name = "Moon", asset = "theme/scenery/moon.jpg", isDark = true,
            base = 0xff575751, keyBackground = 0x99fffaf0, keyText = 0xff22212a,
            accent = 0xff494840, spaceBar = 0x99fffaf0
        ),
        sceneryTheme(
            name = "Sun", asset = "theme/scenery/sun.jpg", isDark = true,
            base = 0xff873a27, keyBackground = 0x99fff1dd, keyText = 0xff341911,
            accent = 0xffab401d, spaceBar = 0x99fff1dd
        ),
        spaceTheme("Mercury", 0xff3b383c, 0xff524e54),
        spaceTheme("Venus", 0xff643f26, 0xff8b5736),
        sceneryTheme(
            name = "Mars", asset = "theme/scenery/mars.jpg", isDark = true,
            base = 0xff793e2c, keyBackground = 0x99ffffff, keyText = 0xff181b22,
            accent = 0xff9c3a1b, spaceBar = 0xaaffffff
        ),
        sceneryTheme(
            name = "Jupiter", asset = "theme/scenery/jupiter.jpg", isDark = true,
            base = 0xff604e47, keyBackground = 0x99ffffff, keyText = 0xff181b22,
            accent = 0xff854e2e, spaceBar = 0xaaffffff
        ),
        sceneryTheme(
            name = "Saturn", asset = "theme/scenery/saturn.jpg", isDark = true,
            base = 0xff615139, keyBackground = 0x99ffffff, keyText = 0xff181b22,
            accent = 0xff765520, spaceBar = 0xaaffffff
        ),
        spaceTheme("Uranus", 0xff274753, 0xff366373),
        spaceTheme("Neptune", 0xff253266, 0xff33468e),
        spaceTheme("Pluto", 0xff5d4033, 0xff815a48),
        spaceTheme("Halley", 0xff564651, 0xff614e59),
    )

    val ZodiacThemes = listOf(
        spaceTheme("Aries", 0xff56323a, 0xff784551),
        spaceTheme("Taurus", 0xff1c4c54, 0xff276a75),
        spaceTheme("Gemini", 0xff583f26, 0xff7a5835),
        spaceTheme("Cancer", 0xff4e4744, 0xff6d635f),
        spaceTheme("Leo", 0xff35394e, 0xff4a506c),
        spaceTheme("Virgo", 0xff4a413c, 0xff635148),
        spaceTheme("Libra", 0xff363e47, 0xff4b5663),
        spaceTheme("Scorpius", 0xff5c3126, 0xff814435),
        spaceTheme("Sagittarius", 0xff534449, 0xff6a4d4c),
        spaceTheme("Capricornus", 0xff483f38, 0xff65574e),
        spaceTheme("Aquarius", 0xff5c3423, 0xff804931),
        spaceTheme("Pisces", 0xff45434b, 0xff57515e),
    )

    val UniverseThemes = SolarThemes + ZodiacThemes

    /**
     * Photographic nature presets (PDF §17 自然风景), painted from the shipped 1440×720 WebP files.
     *
     * The photo is the gallery cover. Its sampled base colour fills the keyboard and candidate bar.
     *
     * `name` is a stable English id (it is what the preference stores); the gallery label comes
     * from `theme_scenery_*` strings, so switching language never rewrites a saved theme.
     */
    val SceneryThemes = listOf(
        sceneryTheme(
            name = "Sanxia", asset = "theme/scenery/sanxia.webp",
            base = 0xff667177, keyBackground = 0x8cffffff, keyText = 0xff1b2029,
            accent = 0xffff46585a, spaceBar = 0x8cffffff
        ),
        sceneryTheme(
            name = "Nantaihang", asset = "theme/scenery/nantaihang.webp",
            base = 0xff536d68, keyBackground = 0x8cffffff, keyText = 0xff20262b,
            accent = 0xffff30564b, spaceBar = 0x8cffffff
        ),
        sceneryTheme(
            name = "Hutiaoxia", asset = "theme/scenery/hutiaoxia.webp",
            base = 0xff586451, keyBackground = 0x8cffffff, keyText = 0xff161b22,
            accent = 0xffff414f38, spaceBar = 0x8cffffff
        ),
        sceneryTheme(
            name = "Everest", asset = "theme/scenery/everest.jpg", isDark = false,
            base = 0xff87552d, keyBackground = 0x99ffffff, keyText = 0xff181b22,
            accent = 0xff874416, spaceBar = 0xaaffffff
        ),
        sceneryTheme(
            // Keep legacy IDs for stored appearance and keycap data.
            name = "Putuo", asset = "theme/scenery/anqing.webp", isDark = false,
            base = 0xff93501c, keyBackground = 0x99ffffff, keyText = 0xff181b22,
            accent = 0xff76370f, spaceBar = 0xaaffffff
        ),
        landscape("Hangzhou", "scenery", 0xff466657, 0xff265442),
        sceneryTheme(
            name = "Xinyang", asset = "theme/scenery/xinyang.webp",
            base = 0xff586d37, keyBackground = 0xdffffef9, keyText = 0xff162611,
            accent = 0xff38521f, spaceBar = 0xeafffdf7
        ),
        landscape("Seine", "scenery", 0xff53677b, 0xff30476a),
        landscape("Thames", "scenery", 0xff466785, 0xff165679),
    )

    /**
     * Human-landmark presets (PDF §17 人文景观): same construction as [SceneryThemes], one photo per
     * preset. Keycaps are the same 55 % white over the theme colour. Each
     * palette takes its base from the photo's dominant colour and its accent from the second one.
     */
    val LandmarkThemes = listOf(
        sceneryTheme(
            name = "Nalanda", asset = "theme/landmark/nalanda.jpg",
            base = 0xff91502b, keyBackground = 0x8cffffff, keyText = 0xff2a1c14,
            accent = 0xffff7c3d20, spaceBar = 0x8cffffff
        ),
        sceneryTheme(
            name = "Louvre", asset = "theme/landmark/louvre.jpg", isDark = true,
            base = 0xff514e4b, keyBackground = 0x8cffffff, keyText = 0xff2a2118,
            accent = 0xffff725738, spaceBar = 0x8cffffff
        ),
        sceneryTheme(
            name = "Communards", asset = "theme/landmark/communards.jpg", isDark = false,
            base = 0xff54554a, keyBackground = 0x99ffffff, keyText = 0xff181b22,
            accent = 0xff485337, spaceBar = 0xaaffffff
        ),
        sceneryTheme(
            name = "Pantheon", asset = "theme/landmark/pantheon.jpg", isDark = false,
            base = 0xff766352, keyBackground = 0x99ffffff, keyText = 0xff181b22,
            accent = 0xff73492a, spaceBar = 0xaaffffff
        ),
        sceneryTheme(
            name = "Academy", asset = "theme/landmark/academy.jpg", isDark = false,
            base = 0xff785849, keyBackground = 0x99ffffff, keyText = 0xff181b22,
            accent = 0xff704331, spaceBar = 0xaaffffff
        ),
        landscape("Jinhua", "landmark", 0xff576579, 0xff455e79),
        landscape("Hesse", "landmark", 0xff706147, 0xff704033),
        landscape("Berlin", "landmark", 0xff606368, 0xff393d42),
        landscape("Paris", "landmark", 0xff515151, 0xff343434),
    )

    private fun landscape(name: String, folder: String, base: Long, accent: Long) =
        sceneryTheme(name, "theme/$folder/${name.lowercase()}.webp", base, 0x99ffffff,
            0xff181b22, accent, 0xaaffffff)

    // Use the second colour of the photograph on modifiers, leaving typing keys neutral.
    // Integer arithmetic keeps this palette available before Android Views are created.
    private fun sceneFunctionKey(name: String, accent: Int): Int {
        when (name) {
            "Xinyang" -> return 0xe0dae8bf.toInt() // foliage against the white road
            "Everest" -> return 0xc2ffe0ac.toInt()
            "Putuo" -> return 0xc4ffdcad.toInt()
            "Seine" -> return 0xbce0d9de.toInt()
            "Thames" -> return 0xbcc4e1ef.toInt()
            "Berlin", "Paris", "Mercury", "Moon" -> return 0xbcd6d6d6.toInt()
            "Earth" -> return 0xbcd4eafb.toInt()
            "Sun" -> return 0xbcffccae.toInt()
            "Saturn" -> return 0xbceee0ba.toInt()
        }
        fun tint(channel: Int) = (3 * 255 + ((accent ushr channel) and 255)) / 4
        return (0xbc shl 24) or (tint(16) shl 16) or (tint(8) shl 8) or tint(0)
    }

    private fun sceneryTheme(
        name: String,
        asset: String,
        base: Number,
        keyBackground: Number,
        keyText: Number,
        accent: Number,
        spaceBar: Number,
        isDark: Boolean = false
    ) = Theme.Builtin(
        name = name,
        isDark = isDark,
        backgroundColor = base,
        barColor = base,
        keyboardColor = base,
        keyBackgroundColor = keyBackground,
        keyTextColor = keyText,
        candidateTextColor = 0xffffffff,
        candidateLabelColor = 0xd9ffffff,
        candidateCommentColor = 0xb3ffffff,
        altKeyBackgroundColor = sceneFunctionKey(name, accent.toInt()),
        altKeyTextColor = keyText,
        accentKeyBackgroundColor = accent,
        accentKeyTextColor = 0xffffffff,
        keyPressHighlightColor = (accent.toInt() and 0xffffff) or 0x40000000,
        keyShadowColor = 0x4d000000,
        popupBackgroundColor = base,
        popupTextColor = 0xffffffff,
        spaceBarColor = spaceBar,
        dividerColor = 0x33ffffff,
        clipboardEntryColor = keyBackground,
        genericActiveBackgroundColor = accent,
        genericActiveForegroundColor = 0xffffffff,
        backgroundAsset = asset
    )

    val BuiltinThemes = listOf(
        PenguinTheme.Light, PenguinTheme.Dark,
        ThemePreset.MaterialLight,
        ThemePreset.MaterialDark,
        ThemePreset.PixelLight,
        ThemePreset.PixelDark,
        ThemePreset.NordLight,
        ThemePreset.NordDark,
        ThemePreset.DeepBlue,
        ThemePreset.Monokai,
        ThemePreset.AMOLEDBlack,
    ) + GradientThemes + SceneryThemes + LandmarkThemes + UniverseThemes

    val DefaultTheme = ThemePreset.PixelDark

    private var monetThemes = listOf(ThemeMonet.getLight(), ThemeMonet.getDark())

    private val customThemes: MutableList<Theme.Custom> = ThemeFilesManager.listThemes()

    fun getTheme(name: String) =
        customThemes.find { it.name == name } ?: monetThemes.find { it.name == name }
            ?: BuiltinThemes.find { it.name == name }

    /**
     * Theme ids that earlier builds wrote into the preference before the scenery presets got their
     * stable English ids. Kept in one place: a saved selection is resolved through this map instead
     * of silently falling back to the default theme.
     */
    private val LegacyThemeAliases = mapOf(
        "刘看山·浅色" to "南看海·浅色", "刘看山·深色" to "南看海·深色",
        "武斗酷猫·浅色" to "南看海·浅色", "武斗酷猫·深色" to "南看海·深色",
        // Gradients: older builds stored the Chinese display name (with or without its variant
        // suffix) as the theme id, so both spellings are accepted.
        "晨雾" to "DawnMistLight", "晨雾·浅色" to "DawnMistLight", "晨雾·深色" to "DawnMistDark",
        "极光" to "AuroraLight", "极光·浅色" to "AuroraLight", "极光·深色" to "AuroraDark",
        "潟湖" to "LagoonLight", "潟湖·浅色" to "LagoonLight", "潟湖·深色" to "LagoonDark",
        "巫峡" to "Sanxia",
        "锡崖沟" to "Nantaihang",
        "虎跳峡" to "Hutiaoxia",
        // Intermediate builds briefly used the corrected Chinese names as ids.
        "三峡" to "Sanxia",
        "南太行" to "Nantaihang",
    )

    /** Looks a theme up by id, following [LegacyThemeAliases] for names saved by older builds. */
    fun resolveTheme(name: String): Theme? =
        getTheme(name) ?: LegacyThemeAliases[name]?.let { getTheme(it) }

    fun getAllThemes() = customThemes + monetThemes + BuiltinThemes

    fun refreshThemes() {
        customThemes.clear()
        customThemes.addAll(ThemeFilesManager.listThemes())
        activeTheme = evaluateActiveTheme()
    }

    /**
     * [backing property](https://kotlinlang.org/docs/properties.html#backing-properties)
     * of [activeTheme]; holds the [Theme] object currently in use
     */
    private lateinit var _activeTheme: Theme

    var activeTheme: Theme
        get() = _activeTheme
        private set(value) {
            if (_activeTheme == value) return
            _activeTheme = value
            fireChange()
        }

    var inputSessionActive=false
        set(value) { if(field!=value) { field=value;fireChange() } }
    var styleRevision=0L
        private set
    private var isDarkMode = false

    private val onChangeListeners = WeakHashSet<OnThemeChangeListener>()

    // A draft only affects the theme being edited. A null colour explicitly previews a reset.
    // Notify attached keyboards without recreating windows or writing preferences on each frame.
    private data class ColorDraft(val owner: Any, val name: String, val color: Int?)
    private var colorDraft: ColorDraft? = null
    internal val colorListeners = WeakHashSet<OnThemeChangeListener>()

    internal fun primaryColor(context: Context, theme: Theme): Int? {
        val draft = colorDraft
        if (draft?.name == theme.name) return draft.color
        return KeycapStyle.read(context, theme.name).primaryColor
    }

    internal fun previewColor(owner: Any, theme: Theme, color: Int?) {
        val old = colorDraft
        if (old?.owner === owner && old.name == theme.name && old.color == color) return
        colorDraft = ColorDraft(owner, theme.name, color)
        if (theme.name == activeTheme.name || old?.name == activeTheme.name)
            colorListeners.toList().forEach { it.onThemeChange(activeTheme) }
    }

    internal fun endColorPreview(owner: Any) {
        val old = colorDraft ?: return
        if (old.owner !== owner) return
        colorDraft = null
        if (old.name == activeTheme.name) colorListeners.toList().forEach { it.onThemeChange(activeTheme) }
    }

    fun addOnChangedListener(listener: OnThemeChangeListener) {
        onChangeListeners.add(listener)
    }

    fun removeOnChangedListener(listener: OnThemeChangeListener) {
        onChangeListeners.remove(listener)
    }

    private fun fireChange() {
        updateGlass()
        onChangeListeners.toList().forEach { it.onThemeChange(_activeTheme) }
    }

    internal fun refreshAppearanceFont() {
        styleRevision++
        fireChange()
    }

    val prefs = AppPrefs.getInstance().registerProvider(::ThemePrefs)

    fun saveTheme(theme: Theme.Custom) {
        val index = customThemes.indexOfFirst { it.name == theme.name }
        val previous = customThemes.getOrNull(index)
        val labelOnly = previous != null && previous.copy(displayName = theme.displayName) == theme
        ThemeFilesManager.saveThemeFiles(theme, preserveOrder = labelOnly)
        if (index >= 0) customThemes[index] = theme else customThemes.add(0, theme)
        if (activeTheme.name == theme.name) {
            activeTheme = evaluateActiveTheme()
        }
    }

    fun deleteTheme(name: String) {
        customThemes.find { it.name == name }?.also {
            ThemeFilesManager.deleteThemeFiles(it)
            customThemes.remove(it)
        }
        if (activeTheme.name == name) {
            activeTheme = evaluateActiveTheme()
        }
    }

    private var changingAppearance = false

    // A single selection writes several preferences. Do not publish the old
    // system slot or a partly updated palette between synchronous callbacks.
    private inline fun changeAppearance(update: () -> Unit) {
        changingAppearance = true
        try {
            update()
        } finally {
            changingAppearance = false
            val next = evaluateActiveTheme()
            if (activeTheme == next) fireChange() else activeTheme = next
        }
    }

    /** Apply restored appearance settings together and refresh the keyboard once. */
    internal fun applyRestoredAppearance(update: () -> Unit) = changeAppearance {
        update()
        styleRevision++
    }

    fun setNormalModeTheme(theme: Theme) = changeAppearance {
        if (!isCharacter(theme)) {
            prefs.appearanceFamily.setValue("")
            prefs.penguinEnabled.setValue(false)
        } else {
            prefs.mascotTheme.setValue(ThemePrefs.MascotTheme.Penguin)
            val followSystem = prefs.followSystemDayNightTheme.getValue()
            prefs.penguinAppearance.setValue(
                if (followSystem) ThemePrefs.PenguinAppearance.Auto
                else if (theme.isDark) ThemePrefs.PenguinAppearance.Dark
                else ThemePrefs.PenguinAppearance.Light
            )
            prefs.penguinEnabled.setValue(true)
            return@changeAppearance // Keep the previous ordinary theme for the restore action.
        }
        prefs.originalAppearance.setValue(ThemePrefs.PenguinAppearance.Auto)
        // Apply to the currently visible slot, even for a dark photo selected in daylight.
        // Preserve the user's other slot when the system switches modes.
        if (prefs.followSystemDayNightTheme.getValue()) {
            if (isDarkMode) prefs.darkModeTheme.setValue(theme) else prefs.lightModeTheme.setValue(theme)
        }
        prefs.normalModeTheme.setValue(theme)
    }

    val appearanceMode: ThemePrefs.PenguinAppearance
        get() {
            if (prefs.penguinEnabled.getValue()) return prefs.penguinAppearance.getValue()
            val mode = prefs.originalAppearance.getValue()
            if (mode != ThemePrefs.PenguinAppearance.Auto || prefs.followSystemDayNightTheme.getValue()) return mode
            return if (activeTheme.isDark) ThemePrefs.PenguinAppearance.Dark else ThemePrefs.PenguinAppearance.Light
        }

    fun setAppearance(mode: ThemePrefs.PenguinAppearance) {
        if (prefs.penguinEnabled.getValue()) prefs.penguinAppearance.setValue(mode)
        else {
            val source = activeTheme.name
            changeAppearance {
                prefs.appearanceFamily.setValue(source)
                prefs.originalAppearance.setValue(mode)
                prefs.followSystemDayNightTheme.setValue(mode == ThemePrefs.PenguinAppearance.Auto)
            }
        }
    }

    internal val previewDark: Boolean
        get() = PenguinPolicy.dark(appearanceMode.ordinal, isDarkMode, powerSaveMode)

    internal fun characterPreview(theme: Theme): Theme {
        val dark = previewDark
        return when {
            isPenguin(theme) -> if (dark) PenguinTheme.Dark else PenguinTheme.Light
            else -> theme
        }
    }

    fun cycleAppearance() = setAppearance(appearanceMode.next())

    fun isPenguin(theme: Theme = activeTheme) = PenguinTheme.isPenguin(theme)
    fun isCharacter(theme: Theme = activeTheme) = isPenguin(theme)
    // System broadcasts and every input session refresh this snapshot.
    // Avoid a PowerManager call for every key, touch and animation frame.
    @Volatile private var currentGlass = true
    private fun updateGlass() {
        val enabled = appContext.getSharedPreferences("keycap-style", Context.MODE_PRIVATE)
            .getInt("glass:${_activeTheme.name}", if (prefs.glassEnabled.getValue()) 1 else 0) == 1
        if (enabled == currentGlass) return
        currentGlass = enabled
        // The keyboard and candidate bar share different constraints when glass is active.
        styleRevision++
    }

    internal fun glassFor(style: KeycapStyle) = GlassPolicy.active(style.glass,
        lastSystemState?.second ?: powerSaveMode, Build.VERSION.SDK_INT)
    val glassActive get() = GlassPolicy.active(currentGlass,
        lastSystemState?.second ?: powerSaveMode, Build.VERSION.SDK_INT)
    val powerSaveMode get()=(appContext.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode
    /**
     * 上一次看到的系统状态（深色 / 省电）。键盘每次弹出都会调 [refreshSystemState]，
     * 但绝大多数时候系统状态没变；不缓存的话每次都要重读主题偏好、对自定义主题还要
     * 两次 File.exists，再触发一次全键盘 applyTheme。
     */
    @Volatile private var lastSystemState: Pair<Boolean, Boolean>? = null

    fun refreshSystemState(): Unit = UiTiming.measure("theme.refreshSystemState", 8L) {
        val dark = appContext.resources.configuration.isDarkMode()
        val state = dark to powerSaveMode
        if (state == lastSystemState) return@measure
        lastSystemState = state
        isDarkMode = dark
        val next=evaluateActiveTheme()
        if(activeTheme==next) fireChange() else activeTheme=next
    }
    private val powerReceiver=object:BroadcastReceiver() {
        override fun onReceive(context:Context,intent:Intent) { refreshSystemState() }
    }
    private fun evaluateActiveTheme(): Theme = usableTheme(resolveConfiguredTheme())

    /**
     * A custom theme keeps file paths to its background, and those files can disappear after the
     * theme was loaded (storage cleanup, ejected SD card). Drawing the theme anyway would leave the
     * keyboard with a blank backdrop, so fall back to the built-in default and remember the miss.
     */
    private fun usableTheme(theme: Theme): Theme {
        if (theme !is Theme.Custom) return theme
        val background = theme.backgroundImage ?: return theme
        if (File(background.croppedFilePath).exists() && (background.videoLoop || File(background.srcFilePath).exists())) return theme
        MissingAssetPolicy.report(MissingAssetPolicy.Kind.THEME, theme.name)
        return DefaultTheme
    }

    private fun resolveConfiguredTheme(): Theme {
        if (prefs.penguinEnabled.getValue()) {
            val dark = PenguinPolicy.dark(prefs.penguinAppearance.getValue().ordinal, isDarkMode, powerSaveMode)
            return if (dark) PenguinTheme.Dark else PenguinTheme.Light
        }
        val family = prefs.appearanceFamily.getValue()
        if (family.isNotEmpty()) {
            resolveTheme(family)?.let { source ->
                val dark = PenguinPolicy.dark(prefs.originalAppearance.getValue().ordinal, isDarkMode, powerSaveMode)
                return ThemeAppearance.resolve(source, dark, BuiltinThemes, monetThemes)
            }
        }
        return when (NightModePolicy.originalScheme(prefs.originalAppearance.getValue().ordinal,
            prefs.followSystemDayNightTheme.getValue(), isDarkMode)) {
            1 -> prefs.lightModeTheme
            2 -> prefs.darkModeTheme
            else -> prefs.normalModeTheme
        }.getValue()
    }

    @Keep
    private val onThemePrefsChange = ManagedPreferenceProvider.OnChangeListener { key ->
        if (changingAppearance) return@OnChangeListener
        if (key == prefs.followSystemDayNightTheme.key && prefs.followSystemDayNightTheme.getValue() &&
            prefs.originalAppearance.getValue() != ThemePrefs.PenguinAppearance.Auto) {
            prefs.originalAppearance.setValue(ThemePrefs.PenguinAppearance.Auto)
        }
        if (prefs.dayNightModePrefNames.contains(key)) {
            activeTheme = evaluateActiveTheme()
        } else {
            if(key!=prefs.penguinAnimation.key && key!=prefs.normalModeTheme.key) styleRevision++
            fireChange()
        }
    }

    fun init(configuration: Configuration) {
        isDarkMode = configuration.isDarkMode()
        lastSystemState = isDarkMode to powerSaveMode
        // fire all `OnThemeChangedListener`s on theme preferences change
        prefs.registerOnChangeListener(onThemePrefsChange)
        _activeTheme = evaluateActiveTheme()
        updateGlass()
        ContextCompat.registerReceiver(appContext,powerReceiver,IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),ContextCompat.RECEIVER_EXPORTED)
    }

    fun onSystemPlatteChange(newConfig: Configuration): Unit = UiTiming.measure("theme.paletteChange", 8L) {
        isDarkMode = newConfig.isDarkMode()
        lastSystemState = isDarkMode to powerSaveMode
        monetThemes = listOf(ThemeMonet.getLight(), ThemeMonet.getDark())
        // `ManagedThemePreference` finds a theme with same name in `getAllThemes()`
        // thus `evaluateActiveTheme()` should be called after updating `monetThemes`
        activeTheme = evaluateActiveTheme()
    }

    @RequiresApi(Build.VERSION_CODES.N)
    fun syncToDeviceEncryptedStorage() {
        val ctx = appContext.createDeviceProtectedStorageContext()
        val sp = PreferenceManager.getDefaultSharedPreferences(ctx)
        sp.edit {
            prefs.managedPreferences.forEach {
                it.value.putValueTo(this@edit)
            }
        }
    }

}
