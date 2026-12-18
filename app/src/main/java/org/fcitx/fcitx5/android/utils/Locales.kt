/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AppCompatDelegate

object Locales {

    /** fcitx expects `lang_COUNTRY`; locales without a country must stay plain `lang`. */
    private fun localeToken(l: java.util.Locale): String {
        if (l.country.isEmpty()) return l.language
        return "${l.language}_${l.country}"
    }

    /**
     * fcitx walks the `:`-separated locale tokens left to right when it looks up translations.
     *
     * It only ships `zh_CN` and `zh_TW` translations, but Android can hand us script-only locales
     * such as `zh-Hans-SG` or `zh-Hant-HK`; without a fallback token those resolve to English.
     * The fallback mirrors [canonicalAppLocale]: Hans (and a bare `zh`) is Simplified Chinese,
     * Hant (and TW/HK/MO) is Traditional Chinese.
     */
    internal fun fcitxLocaleChain(locales: List<java.util.Locale>): String {
        val tokens = LinkedHashSet<String>()
        for ((index, l) in locales.withIndex()) {
            // A bare `zh` must not be looked up before its Simplified fallback: plain `zh` is
            // treated as Simplified Chinese by this app.
            if (l.country.isNotEmpty()) tokens.add(localeToken(l))
            if (l.language.equals("zh", ignoreCase = true)) {
                val script = l.script
                val traditional = script.equals("Hant", ignoreCase = true) ||
                    l.country.equals("TW", ignoreCase = true) ||
                    l.country.equals("HK", ignoreCase = true) ||
                    l.country.equals("MO", ignoreCase = true)
                val simplified = !traditional &&
                    (script.equals("Hans", ignoreCase = true) ||
                        l.country.equals("CN", ignoreCase = true) ||
                        l.country.isEmpty())
                if (traditional && !l.country.equals("TW", ignoreCase = true)) {
                    tokens.add("zh_TW")
                } else if (simplified && !l.country.equals("CN", ignoreCase = true)) {
                    tokens.add("zh_CN")
                }
            }
            tokens.add(l.language)
            // since there is not an `en.mo` file, `en` must be the only locale
            // in order to use default english translation
            if (index == 0 && l.language.equals("en", ignoreCase = true)) break
        }
        return tokens.joinToString(":")
    }

    lateinit var fcitxLocale: String
        private set

    lateinit var language: String
        private set

    lateinit var languageWithCountry: String
        private set

    /**
     * The canonical form of a locale the app language applies to.
     *
     * A plain `zh` (or `zh-Hans`) means Simplified Chinese. Without a region Android picks whichever
     * `values-zh-*` folder it finds first, so on a device whose system language is Traditional
     * Chinese a Simplified Chinese app could still read `values-zh-rTW`. Only an explicit region or
     * script (`zh-TW`, `zh-HK`, `zh-MO`, `zh-Hant`) keeps Traditional Chinese.
     */
    fun canonicalAppLocale(locale: java.util.Locale): java.util.Locale {
        if (!locale.language.equals("zh", ignoreCase = true)) return locale
        val traditional = locale.script.equals("Hant", ignoreCase = true) ||
            locale.country.equals("TW", ignoreCase = true) ||
            locale.country.equals("HK", ignoreCase = true) ||
            locale.country.equals("MO", ignoreCase = true)
        return java.util.Locale.Builder()
            .setLanguage("zh")
            .setRegion(if (traditional) "TW" else "CN")
            .build()
    }

    fun onLocaleChange(configuration: Configuration, context: Context? = null) {
        // Per-app language (set by AppCompat) must win over the system configuration, otherwise
        // engine/addon names stay in the system language while the UI switches.
        val frameworkLocales = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context != null)
            context.getSystemService(LocaleManager::class.java)?.applicationLocales else null
        val appLocales = AppCompatDelegate.getApplicationLocales()
        val locales: List<java.util.Locale>? = when {
            frameworkLocales != null && !frameworkLocales.isEmpty ->
                (0 until frameworkLocales.size()).mapNotNull { frameworkLocales[it] }
            !appLocales.isEmpty ->
                (0 until appLocales.size()).mapNotNull { appLocales[it] }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N ->
                (0 until configuration.locales.size()).map { configuration.locales[it] }
            else -> null
        }
        fcitxLocale = if (locales != null) {
            fcitxLocaleChain(locales)
        } else {
            // Older platforms only expose a single locale.
            @Suppress("DEPRECATION")
            configuration.locale.run { "${language}_${country}:$language" }
        }
        languageWithCountry = fcitxLocale.split(':')[0]
        language = languageWithCountry.split('_')[0]
    }

}

/**
 * The language(s) the app itself is set to use, or `null` when it only follows the system.
 *
 * AppCompat applies a per-app locale to activities only. The keyboard lives in the input method
 * service, so its resources keep resolving against the system locale: with a Traditional Chinese
 * system and a Simplified Chinese app the keyboard showed Traditional Chinese strings.
 */
private fun appLocales(context: Context): List<java.util.Locale>? {
    val framework = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        context.getSystemService(LocaleManager::class.java)?.applicationLocales else null
    val compat = AppCompatDelegate.getApplicationLocales()
    val chosen = when {
        framework != null && !framework.isEmpty ->
            (0 until framework.size()).mapNotNull { framework[it] }
        !compat.isEmpty ->
            (0 until compat.size()).mapNotNull { compat[it] }
        else -> return null
    }
    return chosen.map { Locales.canonicalAppLocale(it) }.ifEmpty { null }
}

/**
 * A configuration that applies the app language, or `null` when the resources already resolve in
 * it. Callers must not mutate it.
 */
private fun localizedConfiguration(context: Context): Configuration? {
    val locales = appLocales(context) ?: return null
    val configuration = Configuration(context.resources.configuration)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val applied = configuration.locales
        if (applied.size() == locales.size &&
            (0 until locales.size).all { applied[it].toLanguageTag() == locales[it].toLanguageTag() }
        ) return null
        configuration.setLocales(LocaleList(*locales.toTypedArray()))
    } else {
        @Suppress("DEPRECATION")
        if (configuration.locale.toLanguageTag() == locales[0].toLanguageTag()) return null
        @Suppress("DEPRECATION")
        configuration.locale = locales[0]
    }
    return configuration
}

/**
 * Resources that resolve the app's own strings in the app language instead of the system one.
 *
 * These resources carry no theme, so dialogs, views and window services must keep using a themed
 * context instead (see [withAppLocale]).
 */
fun Context.localizedResources(): Resources =
    localizedConfiguration(this)?.let { createConfigurationContext(it).resources } ?: resources

/**
 * A context that resolves strings in the app language instead of the system one.
 *
 * The wrapper deliberately stays a [ContextThemeWrapper] whose base context is the original one:
 * views created with a plain `createConfigurationContext` result lose the chain that components use
 * to find the service (see `CustomGestureView.imeService`), which silently disabled the backspace
 * clear-all dialog. Its theme id stays zero; callers must wrap it with a real theme afterwards.
 */
fun Context.withAppLocale(): Context =
    localizedConfiguration(this)?.let { configuration ->
        ContextThemeWrapper(this, 0).apply { applyOverrideConfiguration(configuration) }
    } ?: this
