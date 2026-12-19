// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

internal class HyOptions(ctx: Context) {
    val prefs: SharedPreferences = ctx.getSharedPreferences("hy-languages", 0)
    val active get() = HyPrompt.ordered(prefs.getStringSet("enabled", null), prefs.getString("order", null))
    val pair get() = HyPrompt.direction(active, prefs.getInt("from", 0), prefs.getInt("to", 1))
    /** The editor has its own direction. A pill is a quick list, never an allow-list. */
    val editorLanguages get() = HyPrompt.editorOrder(prefs.getString("editor.order", null))

    fun setEditorOrder(tags: Set<String>) {
        require(tags == HyPrompt.languages.toSet())
        prefs.edit().putString("editor.order", tags.joinToString(",")).apply()
    }
    val editorPair get() = HyPrompt.direction(editorLanguages,
        prefs.getInt("editor.from", pair.first), prefs.getInt("editor.to", pair.second))
    val editorAuto get() = prefs.getBoolean("editor.auto", auto())

    fun setEditorDirection(from: Int, to: Int, detect: Boolean) {
        require(from in HyPrompt.languages.indices && to in HyPrompt.languages.indices)
        prefs.edit().putInt("editor.from", from).putInt("editor.to", to)
            .putBoolean("editor.auto", detect).apply()
    }

    val locale = androidx.core.os.ConfigurationCompat.getLocales(ctx.resources.configuration)[0] ?: Locale.getDefault()
    val names = HyPrompt.languages.mapIndexed { i, tag ->
        if (locale.language == "zh" && locale.country != "TW" && locale.script != "Hant") HyPrompt.names[i]
        else Locale.forLanguageTag(if (tag == "zh") "zh-Hans" else tag).getDisplayName(locale)
    }
    fun select(tags: Set<String>) {
        require(tags.count { it in HyPrompt.languages } >= 2)
        val order = tags.joinToString(",")
        val (a, b) = HyPrompt.direction(HyPrompt.ordered(tags, order), pair.first, pair.second)
        prefs.edit().putStringSet("enabled", tags.toSet()).putString("order",order).putInt("from", a).putInt("to", b).apply()
    }
    fun auto() = prefs.getBoolean("auto", false)
    fun direction() = (if (auto()) ctxAuto else names[pair.first]) + " → " + names[pair.second]
    private val ctxAuto = ctx.getString(org.fcitx.fcitx5.android.R.string.hy_detect)
}
