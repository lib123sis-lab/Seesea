// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale
import org.fcitx.fcitx5.android.utils.localizedResources

internal class HyOptions(ctx: Context) {
    val prefs: SharedPreferences = ctx.getSharedPreferences("hy-languages", 0)
    // Preserve old pill-only ordering if the user never customised the full language list.
    val languageOrder get() = HyPrompt.editorOrder(prefs.getString("editor.order", null) ?: prefs.getString("order", null))
    val pair get() = HyPrompt.direction(languageOrder, prefs.getInt("from", 0), prefs.getInt("to", 1))

    fun setOrder(tags: Set<String>) {
        require(tags == HyPrompt.languages.toSet())
        prefs.edit().putString("editor.order", tags.joinToString(",")).apply()
    }
    val editorPair get() = HyPrompt.direction(languageOrder,
        prefs.getInt("editor.from", pair.first), prefs.getInt("editor.to", pair.second))
    val editorAuto get() = prefs.getBoolean("editor.auto", auto())

    fun setEditorDirection(from: Int, to: Int, detect: Boolean) {
        require(from in HyPrompt.languages.indices && to in HyPrompt.languages.indices)
        prefs.edit().putInt("editor.from", from).putInt("editor.to", to)
            .putBoolean("editor.auto", detect).apply()
    }

    private val strings = ctx.localizedResources()
    val locale = androidx.core.os.ConfigurationCompat.getLocales(strings.configuration)[0] ?: Locale.getDefault()
    val names = HyPrompt.languages.mapIndexed { i, tag ->
        if (locale.language == "zh" && locale.country != "TW" && locale.script != "Hant") HyPrompt.names[i]
        else Locale.forLanguageTag(if (tag == "zh") "zh-Hans" else tag).getDisplayName(locale)
    }
    fun auto() = prefs.getBoolean("auto", false)
    fun direction() = (if (auto()) ctxAuto else names[pair.first]) + " → " + names[pair.second]
    private val ctxAuto = strings.getString(org.fcitx.fcitx5.android.R.string.hy_detect)
}
