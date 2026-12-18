/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.preedit

import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import kotlin.math.abs

/**
 * D-07：26 键展开候选「左列」的数据源——当前音节的替代音节。
 *
 * 左列点一下必须**真的改段**（把焦点段那串拼音换成另一个合法音节），而不是像以前那样只
 * 换焦点。这里只做纯计算：给定当前音节，返回「原音节 + 若干可替换音节」，由
 * [PreeditSegmentEditor.replace] 负责真正改串，UI 层负责会话/版本校验。
 *
 * 挑选规则（保守，避免把左列塞满不相关的音节）：
 *  - 同声母（首字母相同）；
 *  - 长度与当前音节相差不超过 1（`ni` 不会给出 `zhuang`）；
 *  - 与当前音节公共前缀越长越靠前，其次长度差小，最后按字典序稳定排序；
 *  - 总量上限 [LIMIT]（含原音节）。
 *
 * 与九键左栏的符号列**不是同一份数据**：那份是 NineKeySideColumn 里的四个标点
 * （`IDLE_SYMBOLS`），这里只产出拼音音节，互不影响。
 */
internal object SyllableAlternatives {

    /** 左列最多显示几个音节（含原音节）。 */
    const val LIMIT = 8

    /**
     * @param reading 当前焦点段的读音（26 键 preedit 里那串字母，未归一也可以）。
     * @param keys 可选注入的音节表，单测用；null 时取 [SingleSyllableChars.syllableKeys]。
     * @return 第一个元素是原音节（归一后），其后是候选替代音节；读音不合法时返回空列表。
     */
    fun forReading(reading: String, keys: Set<String>? = null): List<String> {
        val lower = reading.lowercase()
        if (lower.isEmpty()) return emptyList()
        val all = keys ?: SingleSyllableChars.syllableKeys()
        if (all.isEmpty() || lower !in all) return emptyList()
        val initial = lower.first()
        val peers = all.asSequence()
            .filter { it != lower && it.firstOrNull() == initial }
            .filter { abs(it.length - lower.length) <= 1 }
            .sortedWith(
                compareByDescending<String> { commonPrefixLength(lower, it) }
                    .thenBy { abs(it.length - lower.length) }
                    .thenBy { it }
            )
            .take(LIMIT - 1)
            .toList()
        return listOf(lower) + peers
    }

    private fun commonPrefixLength(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var index = 0
        while (index < limit && a[index] == b[index]) index++
        return index
    }
}
