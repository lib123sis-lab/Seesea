// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import android.os.Build
import org.fcitx.fcitx5.android.core.Action

/** Native chttrans filters engine output only. Local candidates keep their raw rank/selection keys. */
internal object NineKeyScript {
    @Volatile private var traditional = false
    val isTraditional: Boolean get() = traditional
    @Volatile private var table: TraditionalTable? = null

    fun update(actions: Array<Action>): Boolean {
        val toggle = actions.firstOrNull { it.icon.startsWith("fcitx-chttrans") } ?: return false
        val enabled = toggle.icon == "fcitx-chttrans-active" ||
            (toggle.icon == "fcitx-chttrans" && toggle.isChecked)
        if (traditional == enabled) return false
        traditional = enabled
        return true
    }

    /** Non-negative native tickets have already gone through the user's configured chttrans profile.
     * T9 may mirror local words with positional (non-negative) tickets in an expanded grid. */
    fun candidate(context: Context, raw: String, index: Int, verbatim: Boolean = false): String {
        if (!traditional) return raw
        val mirrored = index >= 0 && (NineKeyLocalCandidates.hasLocalChips() ||
            NineKeyLocalCandidates.code() != null || NineKeyLocalCandidates.isPredictionPage())
        return if (needsConversion(index, mirrored, verbatim)) output(context, raw) else raw
    }

    internal fun needsConversion(index: Int, mirrored: Boolean, verbatim: Boolean) =
        !verbatim && index != NineKeyLocalCandidates.PLACEHOLDER_INDEX && (index < 0 || mirrored)

    fun output(context: Context, raw: String): String {
        if (!traditional || raw.none { it in '㐀'..'鿿' }) return raw
        if (Build.VERSION.SDK_INT >= 29) Modern.convert(raw)?.let { return it }
        val mapping = table ?: context.assets.open(TraditionalTable.ASSET).bufferedReader()
            .useLines { TraditionalTable(it) }.also { table = it }
        return mapping.convert(raw)
    }

    @androidx.annotation.RequiresApi(29)
    private object Modern {
        private val converter by lazy {
            runCatching { android.icu.text.Transliterator.getInstance("Hans-Hant") }.getOrNull()
        }
        @Synchronized fun convert(raw: String): String? =
            runCatching { converter?.transliterate(raw) }.getOrNull()
    }
}

/** The native character table lists the default variant first. Used below API 29 and without ICU. */
internal class TraditionalTable(lines: Sequence<String>) {
    companion object { const val ASSET = "usr/share/fcitx5/chttrans/gbks2t.tab" }
    private val chars = CharArray(65536)
    init {
        lines.forEach { line ->
            if (line.length == 2 && chars[line[0].code].code == 0) chars[line[0].code] = line[1]
        }
    }

    fun convert(raw: String) = buildString(raw.length) {
        raw.forEach { append(chars[it.code].takeUnless { c -> c.code == 0 } ?: it) }
    }
}
