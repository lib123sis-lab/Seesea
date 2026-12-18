/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

/**
 * G82: 折叠态候选条的分页切片。
 *
 * [CandidateStripPaging] 只算页数；这里负责把某一页映射回完整列表的下标区间，让点击分页器
 * 真的能换掉候选条上的内容。两个函数都不碰 UI 状态——页码的归零/夹紧由组件在 preedit 或
 * 容量变化时完成，因此这段逻辑可以纯 JVM 单测。
 */
internal object StripPageSlice {

    /**
     * 第 [page] 页（0 基）在 [total] 条完整列表里的下标区间。
     *
     * 越界页码夹到 `[0, pages - 1]`：翻页时候选变少（例如引擎只回了半页）不能让列表变空白，
     * 直接显示最后一页比显示空条更有用。[total] 或 [capacity] 非正时返回空区间，调用方会渲染
     * 一条没有 chip 的条，而不是抛异常。
     */
    fun slice(total: Int, capacity: Int, page: Int): IntRange {
        if (total <= 0 || capacity <= 0) return 0 until 0
        val pages = CandidateStripPaging.pageCount(total, capacity)
        val safePage = page.coerceIn(0, pages - 1)
        val from = safePage * capacity
        return from until minOf(total, from + capacity)
    }

    /** Advance one page, staying at the end when there is no next slice. */
    fun nextPage(page: Int, pages: Int): Int {
        if (pages <= 1) return 0
        return (page.coerceIn(0, pages - 1) + 1).coerceAtMost(pages - 1)
    }
    /** Changed engine candidates belong to a different window; show its first slice. */
    fun pageAfterEngineUpdate(page: Int, previous: Array<String>, incoming: Array<String>): Int =
        if (previous.contentEquals(incoming)) page else 0
}
