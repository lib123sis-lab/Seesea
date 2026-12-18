/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * U2：QWERTY 邻键变体（纯 JVM）。
 *
 * 26 键输入时，误触几乎总是发生在**最后按下的那个键**上（`nihap` 想打 `nihao`）。这里只替换末位
 * 字符，生成最多 [MAX_VARIANTS] 个邻键变体，交给引擎补查；不含原串本身。与
 * `horizontal/CandidateEnhancements.kt` 里既有的 `NeighborCorrection`（任意位置、最多 8 个）
 * 是互补关系：本类是「末位优先」的窄化版本，接在引擎候选为空的兜底分支里先跑。
 *
 * 相邻判定用 8 邻域（左右 + 上下两行），与实体键盘的手指误触范围一致。
 */
internal object NeighborKeyVariants {

    const val MAX_VARIANTS = 3

    private val ROWS = arrayOf(
        "qwertyuiop",
        "asdfghjkl",
        "zxcvbnm",
    )

    /** 每个字母的邻键，顺序固定：先左右，再上一行（左中右），最后下一行（左中右）。 */
    private val NEIGHBORS: Map<Char, List<Char>> = buildMap {
        for (rowIndex in ROWS.indices) {
            val row = ROWS[rowIndex]
            for (column in row.indices) {
                val neighbors = ArrayList<Char>(8)
                row.getOrNull(column - 1)?.let(neighbors::add)
                row.getOrNull(column + 1)?.let(neighbors::add)
                for (dr in intArrayOf(-1, 1)) {
                    val line = ROWS.getOrNull(rowIndex + dr) ?: continue
                    for (dc in -1..1) line.getOrNull(column + dc)?.let(neighbors::add)
                }
                put(row[column], neighbors)
            }
        }
    }

    /** 只接受长度 ≥2 的纯小写 ASCII 串；其它输入（含中文、数字、大写）一律不生成。 */
    fun isEligible(preedit: String): Boolean =
        preedit.length >= 2 && preedit.all { it in 'a'..'z' }

    /**
     * 替换 [preedit] 最后一个字符为邻键，最多 [max] 个变体，保持生成顺序（左右优先、再下一行）。
     * 不包含原串；长度不足或是非 ASCII 串时返回空列表。
     */
    fun variants(preedit: String, max: Int = MAX_VARIANTS): List<String> {
        if (max <= 0 || !isEligible(preedit)) return emptyList()
        val last = preedit[preedit.length - 1]
        val alternatives = NEIGHBORS[last] ?: return emptyList()
        val prefix = preedit.substring(0, preedit.length - 1)
        val out = ArrayList<String>(minOf(max, alternatives.size))
        for (alternative in alternatives) {
            if (out.size >= max) break
            if (alternative == last) continue
            out.add(prefix + alternative)
        }
        return out
    }
}
