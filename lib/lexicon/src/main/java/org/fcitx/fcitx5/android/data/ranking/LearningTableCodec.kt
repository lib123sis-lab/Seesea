// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import java.util.Locale

import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Key
import org.fcitx.fcitx5.android.data.ranking.LearnedWordIndex.Row

/** Stable tab-separated persistence, independent of the background writer and UI. */
object LearningTableCodec {
    class SkipRow(var skips: Int, var lastAtMs: Long)

    fun parse(line: String): Pair<Key, Row>? {
        val trimmed = line.trimEnd('\r')
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('\t')
        if (parts.size != 4) return null
        val code = parts[0].trim().lowercase(Locale.ROOT)
        val word = cleanWord(parts[1]) ?: return null
        val count = parts[2].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        val lastUsed = parts[3].toLongOrNull()?.takeIf { it >= 0L } ?: return null
        if (code.isEmpty()) return null
        return Key(code, word) to Row(count, lastUsed)
    }

    fun cleanWord(word: String): String? {
        val cleaned = word.trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.any { it == '\t' || it == '\n' || it == '\r' }) return null
        return cleaned
    }

    fun serialize(rows: Map<Key, Row>): String {
        if (rows.isEmpty()) return ""
        val sorted = rows.entries.sortedWith(
            compareByDescending<Map.Entry<Key, Row>> { it.value.lastUsedMs }
                .thenBy { it.key.code }
                .thenBy { it.key.word }
        )
        return buildString {
            for ((key, row) in sorted) {
                append(key.code)
                append('\t')
                append(key.word)
                append('\t')
                append(row.count)
                append('\t')
                append(row.lastUsedMs)
                append('\n')
            }
        }
    }

    /**
     * E3: `skips.tsv` 的行格式 —— `code \t word \t skips \t lastAtMs`。
     *
     * 与 `usage.tsv` 同目录、同 TSV 风格，但单独成文件：解析失败时互不影响，备份/清理也能
     * 单独处理。按最近跳过时间倒序，便于 debug。
     */
    fun serializeSkips(skips: Map<Key, SkipRow>): String {
        if (skips.isEmpty()) return ""
        val sorted = skips.entries.sortedWith(
            compareByDescending<Map.Entry<Key, SkipRow>> { it.value.lastAtMs }
                .thenBy { it.key.code }
                .thenBy { it.key.word }
        )
        return buildString {
            for ((key, row) in sorted) {
                append(key.code)
                append('\t')
                append(key.word)
                append('\t')
                append(row.skips)
                append('\t')
                append(row.lastAtMs)
                append('\n')
            }
        }
    }
}
