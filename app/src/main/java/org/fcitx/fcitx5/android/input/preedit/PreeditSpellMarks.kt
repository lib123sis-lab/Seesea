/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

/**
 * 26 键拼写建议的「真·标红」区间计算 —— 纯逻辑，不碰 Android，方便单测。
 *
 * 上游 [org.fcitx.fcitx5.android.data.correction.SpellSuggest.Suggestion] 带 `index` 与
 * `wrong`，即错字在 preedit 里的起始位置与长度；这里把它换成 [IntRange]（闭区间），并负责
 * 把区间裁剪到当前 preedit 文本范围内：
 *
 *  - 文本变了（用户继续敲键、区间整体失效）→ 越界区间被丢弃，不会标到别的字上；
 *  - 空文本 / 空区间 → 空结果，调用方据此清掉样式；
 *  - 重叠区间合并，避免同一段被压多个 span。
 */
internal object PreeditSpellMarks {

    /** 一处错字：起始下标 + 字符长度（与 SpellSuggest.Suggestion 的字段一一对应）。 */
    data class Span(val index: Int, val length: Int)

    /**
     * 把 [ranges]（闭区间）裁剪到 `[0, textLength)`：越界截断、完全落在文本外的丢弃、
     * 空区间丢弃；结果按起点排序，重叠的合并（相邻但不重叠的保持两条）。
     */
    fun clampRanges(textLength: Int, ranges: List<IntRange>): List<IntRange> {
        if (textLength <= 0 || ranges.isEmpty()) return emptyList()
        val starts = ArrayList<Int>(ranges.size)
        val ends = ArrayList<Int>(ranges.size)
        for (range in ranges) {
            val start = range.first.coerceIn(0, textLength)
            // IntRange 的 last 是闭区间末尾，文本下标要 +1 才是边界；
            // `Int.MAX_VALUE` 这类脏值要被夹到 textLength，而不是溢出。
            val end = (range.last.toLong() + 1L).coerceAtMost(textLength.toLong()).toInt()
            if (start >= textLength || end <= start) continue
            starts.add(start)
            ends.add(end)
        }
        if (starts.isEmpty()) return emptyList()
        val order = (0 until starts.size).sortedBy { starts[it] }
        val merged = ArrayList<IntRange>(order.size)
        var currentStart = starts[order[0]]
        var currentEnd = ends[order[0]]
        for (i in 1 until order.size) {
            val start = starts[order[i]]
            val end = ends[order[i]]
            if (start <= currentEnd) {
                // 重叠（或首尾相接）合并成一段。
                if (end > currentEnd) currentEnd = end
            } else {
                merged.add(currentStart until currentEnd)
                currentStart = start
                currentEnd = end
            }
        }
        merged.add(currentStart until currentEnd)
        return merged
    }

    /** [Span] → 闭区间；长度 <= 0 的脏数据直接丢掉。 */
    fun rangesOf(spans: List<Span>): List<IntRange> =
        spans.mapNotNull { span ->
            if (span.length <= 0 || span.index < 0) null
            else span.index until (span.index + span.length)
        }
}
