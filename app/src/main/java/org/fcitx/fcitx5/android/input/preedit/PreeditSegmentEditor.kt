/*
 * Copyright (C) 2026 Fcitx5 for Android Contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package org.fcitx.fcitx5.android.input.preedit

import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars

/**
 * A3「26 键展开改段」的纯逻辑内核。
 *
 * 展开候选页要给用户改「当前这一音节」，而不是整串重打。要落地这件事，先把三件与 View 无关
 * 的事算清楚：
 *
 *  1. 26 键的 preedit 是一串字母，得按拼音音节切成段（[split]）；
 *  2. 光标停在哪一段上，就是左列要显示的焦点段（[focusedIndex]）；
 *  3. 用户点了一个备选，只替换焦点段的字母，其余段与光标位置都要保持（[replace]）。
 *
 * 音节合法性由调用方注入：生产代码传 `SingleSyllableChars::hasReading`，单测传集合，这样这套
 * 规则在没有词典的 JVM 里也能被完整覆盖。会话/版本号竞态防护也在这一层做（[Session]）。
 */
internal object PreeditSegmentEditor {

    /** 一个合法的拼音音节最多 6 个字母（zhuang/chuang/shuang）。 */
    const val MAX_SYLLABLE_LENGTH = 6

    /** 一次替换的结果。 */
    data class Replacement(
        /** 替换后的完整 preedit，未选中的段原样保留。 */
        val preedit: String,
        /** 替换后光标应落在的位置（码点计）。 */
        val caret: Int,
        /** 被替换的那段原文，日志与单测用。 */
        val replaced: String,
        /** 新写入焦点段的字母。 */
        val inserted: String,
    )

    /**
     * 收集所有「段」的可能终点，返回可用分段。
     *
     * [reading] 负责判断一段字母是否是合法拼音音节；[preedit] 里的小写字母才会被切分，
     * 其它字符（数字、符号、已经上屏的中文）原样跨过，不参与分段。
     */
    fun split(
        preedit: String,
        reading: (String) -> Boolean,
    ): List<IntRange> {
        if (preedit.isEmpty()) return emptyList()
        val n = preedit.length
        // best[i] = 覆盖前 i 个字符所需的最少段数；-1 表示不可达。
        val best = IntArray(n + 1) { -1 }
        val from = IntArray(n + 1) { -1 }
        best[0] = 0
        for (start in 0 until n) {
            if (best[start] < 0) continue
            if (!preedit[start].isAsciiLetter()) {
                // 非字母字符自成一段，保证整串一定能被覆盖。
                if (best[start + 1] < 0 || best[start] + 1 < best[start + 1]) {
                    best[start + 1] = best[start] + 1
                    from[start + 1] = start
                }
                continue
            }
            var runEnd = start
            while (runEnd < n && preedit[runEnd].isAsciiLetter()) runEnd++
            val longest = minOf(MAX_SYLLABLE_LENGTH, runEnd - start)
            var matched = false
            for (len in longest downTo 1) {
                val candidate = preedit.substring(start, start + len)
                if (!isReading(reading, candidate)) continue
                matched = true
                val end = start + len
                if (best[end] < 0 || best[start] + 1 < best[end]) {
                    best[end] = best[start] + 1
                    from[end] = start
                }
            }
            if (!matched) {
                // A letter run that matches no syllable still has to be covered, otherwise the whole
                // preedit would look unsegmentable; fall back to one letter per segment.
                if (best[start + 1] < 0 || best[start] + 1 < best[start + 1]) {
                    best[start + 1] = best[start] + 1
                    from[start + 1] = start
                }
            }
        }
        if (best[n] < 0) return emptyList()
        val spans = ArrayList<IntRange>(best[n])
        var cursor = n
        while (cursor > 0) {
            val start = from[cursor]
            if (start < 0) return emptyList()
            spans.add(start until cursor)
            cursor = start
        }
        spans.reverse()
        return spans
    }

    /**
     * 光标所在（或紧邻其左）的段下标；没有分段时返回 -1。
     *
     * [caret] 是码点位置：光标停在两段之间时取左边那段，与「用户刚打完的字」直觉一致。
     */
    fun focusedIndex(segments: List<IntRange>, caret: Int): Int {
        if (segments.isEmpty()) return -1
        val clamped = caret.coerceAtLeast(0)
        for (index in segments.indices.reversed()) {
            if (segments[index].first < clamped) return index
        }
        return 0
    }

    /**
     * 只替换 [segments] 里下标为 [index] 的那一段，其余段与前后文本保持不变。
     *
     * [inserted] 必须是纯 ASCII 字母：这里只改 preedit 的字母段，中文/符号由引擎另行处理。
     * 返回 null 表示下标越界或输入非法，调用方应保持原状。
     */
    fun replace(
        preedit: String,
        segments: List<IntRange>,
        index: Int,
        inserted: String,
    ): Replacement? {
        if (index !in segments.indices) return null
        if (inserted.isEmpty() || !inserted.all { it.isAsciiLetter() }) return null
        val span = segments[index]
        if (span.first < 0 || span.last >= preedit.length) return null
        val replaced = preedit.substring(span.first, span.last + 1)
        val updated = buildString(preedit.length - replaced.length + inserted.length) {
            append(preedit, 0, span.first)
            append(inserted)
            append(preedit, span.last + 1, preedit.length)
        }
        return Replacement(
            preedit = updated,
            caret = span.first + inserted.length,
            replaced = replaced,
            inserted = inserted,
        )
    }

    /**
     * 会话/版本号防护：引擎回调可能晚于一次新的编辑到达，旧版本的结果必须被丢弃。
     *
     * 每次 preedit 或候选请求都会让 [version] 前进；异步回调带着发起时的版本回来，只有与当前
     * 版本一致才允许写回 UI。
     */
    class Session {
        var version: Int = 0
            private set

        fun bump(): Int {
            version += 1
            return version
        }

        fun isCurrent(candidate: Int): Boolean = candidate == version
    }

    private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

    /**
     * Production binding: the bundled syllable table decides what counts as one syllable.
     *
     * `SingleSyllableChars` is data-backed and cannot run in a plain JVM test, which is why [split]
     * takes the predicate as a parameter; the keyboard uses this overload.
     */
    fun splitWithDictionary(preedit: String): List<IntRange> =
        split(preedit) { syllable -> SingleSyllableChars.hasReading(syllable) }

    private fun isReading(reading: (String) -> Boolean, value: String): Boolean =
        runCatching { reading(value.lowercase()) }.getOrDefault(false)
}
