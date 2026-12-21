/*
 * Copyright (C) 2026 Penguin Lexicon
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex

/**
 * 九键展开窗的追加候选。
 *
 * 历史行为：候选条只发布一屏（约 24–30 条），展开窗在 3 位及以上数字串时
 * `nineKeyBucketExtras` 直接返回空，于是下拉只有那一屏，用户以为候选就这么多。
 * 而键盘其实**已经算好了**深前缀词：发布后 `setExpandedExtra(otherWords)` 会立即写入，
 * 去抖后再补 `full.appendPrefix(48) + index.appendPrefixWords(24)`，通过
 * [NineKeyLocalCandidates.expandedTexts] 就能取到。展开窗只要把它接过来即可，不需要自己扫表
 * （曾因深扫 150k 词库造成 35150ms 卡顿）。
 *
 * 本对象只做纯合并：去重、保序、限长、丢掉「候选等于数字串」的噪声。
 */
internal object NineKeyExpandedExtras {

    /** 展开窗最多追加多少条；键盘的深扫本身有界，这里再兜一层防止异常数据撑爆列表。 */
    const val MAX_EXTRA: Int = 160

    /** Recall only an explicitly chosen, complete initials group for the current digit run. */
    fun selectedInitials(
        table: Map<String, List<PinyinAbbrevIndex.Entry>>,
        code: String,
        selected: String?,
    ): List<String> {
        if (code.length !in 2..3 || selected == null || selected.length != code.length) return emptyList()
        val key = NineKeyInitialsFilter.apply(code, selected)
        if (key.length != code.length) return emptyList()
        return table[key].orEmpty().take(32).map { it.word }
    }

    /** Interleave at most two already recalled short initials after the leading
     * grid rows. Mirrored strip entries retain their relative order. Move complete
     * pairs so an expanded-only label never borrows another candidate's action. */
    fun interleaveInitials(
        cells: List<Pair<String, Int>>, exact: List<String>, mirrored: Set<String>
    ): List<Pair<String, Int>> {
        if (cells.size <= 12 || exact.isEmpty()) return cells
        var result: MutableList<Pair<String, Int>>? = null
        var slot = 10
        for (word in exact) {
            if (word in mirrored) continue
            val from = (result ?: cells).indexOfFirst { it.first == word }
            // Entries already near the front need no additional space.
            if (from <= slot) continue
            val ordered = result ?: cells.toMutableList().also { result = it }
            ordered.add(slot, ordered.removeAt(from))
            if (slot == 14) break
            slot = 14
        }
        return result ?: cells
    }

    /** Expanded-only exact initials consume the full current short code, never a stale run. */
    fun consumesWholeShortRun(
        code: String, current: String, word: String, strip: List<String>, expanded: List<String>,
        exactWords: List<String>,
    ): Boolean = code == current && code.length in 2..3 && word !in strip &&
        word in expanded && word in exactWords

    /** Exact short initials only. The generated asset is bounded per bucket and preloaded. */
    fun shortInitials(table: NineKeyTable, code: String): List<String> {
        if (code.length !in 2..3 || code.any { it !in '2'..'9' }) return emptyList()
        val words = ArrayList<String>(32)
        table.appendWords(code, words, 32)
        return words
    }

    /**
     * @param existing 展开窗已有的候选（候选条快照），结果里不会重复
     * @param code 当前数字串，用来过滤「候选就是数字本身」的噪声
     * @param expanded [NineKeyLocalCandidates.expandedTexts] 的结果，最强在前
     * @param bucket 便宜的桶内补字（仅 ≤2 位调用方提供），排在 [expanded] 之后
     */
    fun merge(
        existing: List<String>,
        code: String,
        expanded: List<String>,
        bucket: List<String> = emptyList(),
        isHidden: (String) -> Boolean = { false },
    ): List<String> {
        if (expanded.isEmpty() && bucket.isEmpty()) return emptyList()
        val seen = HashSet<String>(existing.size * 2 + expanded.size + bucket.size)
        existing.forEach { seen += it }
        val out = ArrayList<String>(minOf(MAX_EXTRA, expanded.size + bucket.size))
        fun offer(word: String) {
            if (out.size >= MAX_EXTRA) return
            if (word.isBlank()) return
            if (isHidden(word)) return
            if (code.isNotEmpty() && word == code) return
            if (seen.add(word)) out += word
        }
        expanded.forEach(::offer)
        bucket.forEach(::offer)
        return out
    }
}
