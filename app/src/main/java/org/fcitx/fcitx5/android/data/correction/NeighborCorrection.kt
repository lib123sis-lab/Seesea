/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.correction

import android.content.Context

/**
 * 26 键邻键纠错：只对长度 >= 2 的 ASCII preedit 生效。
 *
 * The engine has no public "spell these pinyin variants" API, so the strip queries the same
 * read-only sentence-candidate path the correction pipeline uses. Variants are capped at
 * [MAX_VARIANTS] per keystroke and shown only as extra chips; the exact engine order is untouched.
 */
internal object NeighborCorrection {

    const val MAX_VARIANTS = 8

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

    internal fun adjacent(typed: Char, replacement: Char): Boolean =
        neighbors[typed]?.contains(replacement) == true

    fun enabled(context: Context): Boolean = CorrectionPolicy.read(context).let {
        it.active || it.mask != 0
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
     * Single-key substitutions, in a stable order: spread positions, keyboard-neighbour
     * order. Identical variants are removed and the result is capped at [MAX_VARIANTS].
     */
    fun variants(preedit: String, max: Int = MAX_VARIANTS): List<String> {
        if (!isEligible(preedit) || max <= 0) return emptyList()
        val out = LinkedHashSet<String>(max * 2)
        val count = minOf(preedit.length, max)
        for (round in 0..7) for (slot in 0 until count) {
            val i = slot * preedit.lastIndex / maxOf(count - 1, 1)
            val replacement = neighbors[preedit[i].lowercaseChar()]?.getOrNull(round) ?: continue
            out.add(preedit.replaceRange(i, i + 1, replacement.toString()))
            if (out.size >= max) return out.toList()
        }
        return out.toList()
    }
}
