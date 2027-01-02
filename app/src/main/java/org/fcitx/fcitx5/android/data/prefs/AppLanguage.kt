/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.prefs

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.R

/** Per-app language choice: follow the system or pin one of the bundled locales. */
object AppLanguage {
    internal const val KEY = "app_language"
    // Only the bundled UI languages are offered; translation targets stay untouched.
    val tags = listOf("", "zh-CN", "zh-TW", "en")

    fun label(context: Context, tag: String): String = when (tag) {
        "" -> context.getString(R.string.settings_language_system)
        "en" -> context.getString(R.string.settings_language_en)
        "zh-CN" -> context.getString(R.string.settings_language_zh_cn)
        "zh-TW" -> context.getString(R.string.settings_language_zh_tw)
        else -> tag
    }

    fun current(context: Context): String {
        // On Android 13+ the framework owns the per-app locale; the stored value may be stale if
        // the user changed it from system settings, so prefer the live value.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val list = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            if (list != null && !list.isEmpty) return list.toLanguageTags().substringBefore(",")
            return ""
        }
        return PreferenceManager.getDefaultSharedPreferences(context).getString(KEY, "").orEmpty()
    }

    fun apply(context: Context, tag: String) {
        // Selecting the current language must not recreate the activity or restart the engine.
        if (tag == current(context)) return
        PreferenceManager.getDefaultSharedPreferences(context).edit().putString(KEY, tag).apply()
        setLocales(tag)
    }

    /** Before Android 13 the preference is already committed, so compare the active locale instead. */
    internal fun applyRestored(context: Context, tag: String) {
        val active = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) current(context)
            else AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',')
        if (active != tag) setLocales(tag)
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val refreshEngine = Runnable { runCatching { FcitxDaemon.restartFcitx() } }

    private fun setLocales(tag: String) {
        val compat = if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
        else LocaleListCompat.forLanguageTags(tag)
        // AppCompat already forwards the per-app locale to the framework on Android 13+; setting
        // LocaleManager as well triggers a second configuration change (visible jank).
        AppCompatDelegate.setApplicationLocales(compat)
        // fcitx5 loads addon/engine translations once at startup with its own locale. Restart it
        // only after the activity recreation settles, otherwise the toggle stutters or crashes.
        mainHandler.removeCallbacks(refreshEngine)
        mainHandler.postDelayed(refreshEngine, 900L)
    }
}
