/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * U2：九键（T9）邻键替换容错内核（纯 JVM，不接线）。
 *
 * 九键上相邻按键极容易按错：`4`/`5`/`6` 在同一行相邻，`7`/`8`/`9` 也一样。只要错一位，
 * 整串数字就切不出任何音节，候选条瞬间清空。本类负责在**精确切分零候选**时给出
 * 「整串只替换一位为物理邻键」的候选码串，交由调用方按原有流程重新查表。
 *
 * 设计约束：
 * - 一次只替换**一位**，不叠加多次替换，避免组合爆炸和噪声候选。
 * - 只做数字串到数字串的纯函数映射，不碰词典、不碰 UI，便于独立测试。
 * - [TRIGGER_MIN_HITS] 只表达阈值语义，是否触发由调用方判断；本类没有状态，可被并发调用。
 *
 * 建议接线点（属主仓库协调，本类不自行接线）：
 * `NineKeySentenceKeyboard.localCandidates(buffer, ordered)` 在精确切分与简拼兜底都取不到
 * 任何候选、即将返回空列表之前，用 [variants] 对 `buffer` 生成变体，逐个走既有的
 * 精确/模糊取词流程，命中则作为容错候选追加（建议标注来源，排序靠后）。
 *
 * 硬约束：**只在精确命中数为 0 时**使用；正常输入（哪怕只有 1 条候选）绝不能走这条路径，
 * 否则会用邻键噪声污染候选条。判断口径即 `exactHits <= TRIGGER_MIN_HITS`。
 */
internal object NineKeyNeighborTolerance {

    /**
     * 精确切分命中数阈值：只有当精确命中数 `<=` 该值（即 0 条）时才允许使用邻键容错。
     * 调用方负责统计命中数，本类只提供常量与语义说明。
     */
    const val TRIGGER_MIN_HITS = 0

    /** 默认最多生成的变体数，防止一次误触把候选条刷满。 */
    const val DEFAULT_MAX_VARIANTS = 6

    /** 默认允许参与替换的最长码串长度。 */
    const val DEFAULT_MAX_LENGTH = 12

    /** 九键物理邻接表（数字键盘 3x4 布局），顺序固定，`0` 无邻键。 */
    private val NEIGHBORS: Map<Char, List<Char>> = mapOf(
        '1' to listOf('2', '4'),
        '2' to listOf('1', '3', '5'),
        '3' to listOf('2', '6'),
        '4' to listOf('1', '5', '7'),
        '5' to listOf('2', '4', '6', '8'),
        '6' to listOf('3', '5', '9'),
        '7' to listOf('4', '8'),
        '8' to listOf('5', '7', '9'),
        '9' to listOf('6', '8'),
        '0' to emptyList(),
    )

    /**
     * 返回九键上 [digit] 的物理邻键（上下左右，不含自身）。
     *
     * 只接受 `'0'..'9'`；`'0'` 在 3x4 布局中没有上下左右邻键，返回空列表；
     * 其它字符（字母、标点、全角数字等）同样返回空列表。
     */
    fun neighbors(digit: Char): List<Char> = NEIGHBORS[digit] ?: emptyList()

    /**
     * 对 [code] 生成「只替换一位为邻键」的变体码串。
     *
     * 生成顺序：替换位置从左到右，同一位置上按 [neighbors] 的固定邻键顺序。结果去重、
     * 排除原串，最多 [maxVariants] 条（[maxVariants] `<= 0` 时返回空）。
     * [code] 为空、长度超过 [maxLength]、或含非 `'0'..'9'` 字符时返回空列表。
     *
     * 只做单次替换：若同一个码串可通过多个位置得到（理论上不会发生，邻键不含自身），
     * 以首次出现的顺序保留一条。
     */
    fun variants(
        code: String,
        maxVariants: Int = DEFAULT_MAX_VARIANTS,
        maxLength: Int = DEFAULT_MAX_LENGTH,
    ): List<String> {
        if (maxVariants <= 0 || maxLength <= 0) return emptyList()
        if (code.isEmpty() || code.length > maxLength) return emptyList()
        if (!code.all { it in '0'..'9' }) return emptyList()
        val out = LinkedHashSet<String>(minOf(maxVariants, code.length * 4))
        for (index in code.indices) {
            val digit = code[index]
            for (neighbor in neighbors(digit)) {
                if (neighbor == digit) continue
                val variant = buildString(code.length) {
                    append(code, 0, index)
                    append(neighbor)
                    append(code, index + 1, code.length)
                }
                if (variant == code) continue
                out.add(variant)
                if (out.size >= maxVariants) return out.toList()
            }
        }
        return out.toList()
    }
}
