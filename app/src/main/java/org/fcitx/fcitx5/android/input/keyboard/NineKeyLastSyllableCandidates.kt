/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables

/**
 * Gboard 对齐（实锤 2）：九键左栏输入态显示「最后一个音节」的同键位候选。
 *
 * 例：末音节 digit 串 `426` → `gao/gan/hao/han…`（[NineKeySyllables] 已按词频排序），
 * 取前 [LIMIT] 个；没有音节表（后台还没加载完）时返回空，调用方回退到旧的分段列表。
 *
 * 不足 [LIMIT] 时再补「更短前缀」的候选：Gboard 输入 `ni`（64）会同时给出 `ni/mi` 与
 * 单字母 `n/m`，这些单字母就是前缀 `6` 的合法音节。补全只按「同 digit 前缀」枚举，
 * 不查询引擎的整串 alternate —— 那些是整串变体（实锤 2 里 `ge e tu` 出现 `gddtt`），
 * 不是 Gboard 的最后音节候选。
 */
internal object NineKeyLastSyllableCandidates {

    /** 左栏可读的候选条数；Gboard 同位置只露 4 项。 */
    const val LIMIT = 4

    private val KEY_LETTERS = mapOf(
        '2' to "abc", '3' to "def", '4' to "ghi", '5' to "jkl",
        '6' to "mno", '7' to "pqrs", '8' to "tuv", '9' to "wxyz",
    )

    fun forDigits(code: String, limit: Int = LIMIT): List<String> {
        if (code.isEmpty() || code.length > 6) return emptyList()
        val table = NineKeySyllables.current() ?: return emptyList()
        val result = ArrayList<String>(limit)
        fun add(syllable: String) {
            if (result.size >= limit) return
            if (result.none { it == syllable }) result.add(syllable)
        }
        fun addAll(of: String) = table.entries(of).forEach { add(it.syllable) }
        addAll(code)
        // 用户反馈 ①：单个 digit 时候选常常只有 e/fe 一两个；Gboard 同位置还给该键上的字母
        // （3 → e/f/d），所以单 digit 先补「同 digit 前缀的两字母音节」，再补该键的字母。
        if (result.size < limit && code.length == 1) {
            val digit = code.last()
            for (prefix in table.codes()) {
                if (result.size >= limit) break
                if (prefix.length != 2 || prefix[0] != digit) continue
                addAll(prefix)
            }
            KEY_LETTERS[digit]?.forEach { add(it.toString()) }
        }
        // 前缀从长到短：`64` 先补 `6`（n/m），`426` 先补 `42`（ga/ha）。
        var end = code.length - 1
        while (result.size < limit && end > 0) {
            addAll(code.substring(0, end))
            end -= 1
        }
        return result
    }
}
