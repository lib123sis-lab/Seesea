/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.correction

import android.content.Context
import androidx.core.content.edit
import timber.log.Timber

/**
 * 26 键邻键纠错：只对长度 >= 2 的 ASCII preedit 生效。
 *
 * The engine has no public "spell these pinyin variants" API, so the strip queries the same
 * read-only sentence-candidate path the correction pipeline uses. Variants are capped at
 * [MAX_VARIANTS] per keystroke and shown only as extra chips; the exact engine order is untouched.
 */
internal object NeighborCorrection {

    const val MAX_VARIANTS = 8
    private const val PREFS = "candidate_enhancements"
    private const val KEY_ENABLED = "neighbor_correction"

    private val rows = listOf(
        "qwertyuiop",
        "asdfghjkl",
        "zxcvbnm",
    )

    private val neighbors: Map<Char, String> = buildMap {
        rows.forEachIndexed { rowIndex, row ->
            row.forEachIndexed { column, char ->
                val variant = StringBuilder(8)
                for (dr in -1..1) for (dc in -1..1) {
                    if (dr == 0 && dc == 0) continue
                    val r = rowIndex + dr
                    val c = column + dc
                    val line = rows.getOrNull(r) ?: continue
                    line.getOrNull(c)?.let { variant.append(it) }
                }
                put(char, variant.toString())
            }
        }
    }

    fun enabled(context: Context): Boolean = context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_ENABLED, enabled)
        }
    }

    /** True when the query is worth a correction pass; callers still cap the result. */
    fun isEligible(preedit: String): Boolean =
        preedit.length >= 2 && preedit.all { it in 'a'..'z' || it in 'A'..'Z' }

    /**
     * 邻键纠错只在精确拼音没有任何引擎候选时补位。否则 `zhua` 的 a→z 邻键变体
     * `ahua` 会把「阿华」塞进正常候选里（C 缺陷）。
     */
    fun shouldQuery(preedit: String, engineCandidates: Int): Boolean =
        engineCandidates == 0 && isEligible(preedit)

    /**
     * Single-key substitutions, in a stable order: left-to-right positions, keyboard-neighbour
     * order. Identical variants are removed and the result is capped at [MAX_VARIANTS].
     */
    fun variants(preedit: String, max: Int = MAX_VARIANTS): List<String> {
        if (!isEligible(preedit) || max <= 0) return emptyList()
        val out = LinkedHashSet<String>(max * 2)
        for (i in preedit.indices) {
            val original = preedit[i].lowercaseChar()
            val alternatives = neighbors[original] ?: continue
            for (replacement in alternatives) {
                if (out.size >= max) return out.toList()
                out.add(preedit.substring(0, i) + replacement + preedit.substring(i + 1))
            }
        }
        return out.toList()
    }
}
