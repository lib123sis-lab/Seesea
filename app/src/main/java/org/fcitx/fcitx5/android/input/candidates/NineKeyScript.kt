// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import android.os.Build
import org.fcitx.fcitx5.android.core.Action

/** Native chttrans does not see local T9 results. Keep raw words as rank/selection keys. */
internal object NineKeyScript {
    @Volatile private var traditional = false
    private var table: CharArray? = null

    fun update(actions: Array<Action>): Boolean {
        val toggle = actions.firstOrNull { it.icon.startsWith("fcitx-chttrans") } ?: return false
        val enabled = toggle.icon == "fcitx-chttrans-active" ||
            (toggle.icon == "fcitx-chttrans" && toggle.isChecked)
        if (traditional == enabled) return false
        traditional = enabled
        return true
    }

    fun label(context: Context, raw: String): String =
        if (traditional && (NineKeyLocalCandidates.hasLocalChips() ||
                NineKeyLocalCandidates.code() != null || NineKeyLocalCandidates.isPredictionPage()))
            output(context, raw) else raw

    fun output(context: Context, raw: String): String {
        if (!traditional || raw.none { it in '㐀'..'鿿' }) return raw
        if (Build.VERSION.SDK_INT >= 29) Modern.convert(raw)?.let { return it }
        val mapping = table ?: context.assets.open("usr/share/fcitx5/chttrans/gbks2t.tab").bufferedReader().useLines { lines ->
            CharArray(65536).also { chars ->
                lines.forEach { line ->
                    if (line.length == 2 && chars[line[0].code].code == 0) chars[line[0].code] = line[1]
                }
            }
        }.also { table = it }
        return buildString(raw.length) { raw.forEach { append(mapping[it.code].takeUnless { c -> c.code == 0 } ?: it) } }
    }

    @androidx.annotation.RequiresApi(29)
    private object Modern {
        private val converter by lazy {
            runCatching { android.icu.text.Transliterator.getInstance("Hans-Hant") }.getOrNull()
        }
        @Synchronized fun convert(raw: String): String? = converter?.transliterate(raw)
    }
}
