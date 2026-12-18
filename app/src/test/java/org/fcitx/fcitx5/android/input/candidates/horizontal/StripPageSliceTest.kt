/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G82: 折叠态候选条的分页器点击后必须真的换内容。这里锁住两件事：
 * 1. 第 n 页恰好是完整列表里 `[n*capacity, min(total,(n+1)*capacity))` 那一段；
 * 2. 页码在尾页/非法输入下的行为（循环或夹紧）是确定的。
 */
class StripPageSliceTest {

    private val full = (0 until 10).toList()

    /** 首页：从 0 开始，正好一页容量。 */
    @Test
    fun firstPageStartsAtZeroAndFillsCapacity() {
        val range = StripPageSlice.slice(total = 10, capacity = 4, page = 0)
        assertEquals(0, range.first)
        assertEquals(3, range.last)
        assertEquals(full.subList(0, 4), full.subList(range.first, range.last + 1))
    }

    /** 末页：只取剩下的 2 条，不能越过 total。 */
    @Test
    fun lastPageIsPartialAndStopsAtTotal() {
        val range = StripPageSlice.slice(total = 10, capacity = 4, page = 2)
        assertEquals(8, range.first)
        assertEquals(9, range.last)
        assertEquals(full.subList(8, 10), full.subList(range.first, range.last + 1))
    }

    /** 越界页码夹紧：太大回最后一页，负数回第一页，任何一页都不为空。 */
    @Test
    fun outOfRangePageClampsIntoTheList() {
        val tooFar = StripPageSlice.slice(total = 10, capacity = 4, page = 99)
        assertEquals(8, tooFar.first)
        assertEquals(9, tooFar.last)
        val negative = StripPageSlice.slice(total = 10, capacity = 4, page = -3)
        assertEquals(0, negative.first)
        assertEquals(3, negative.last)
        assertFalse("clamped pages must never be empty", tooFar.isEmpty())
        assertFalse("clamped pages must never be empty", negative.isEmpty())
    }

    /** Swiping forward at the last page keeps the final candidates visible. */
    @Test
    fun forwardAtEndKeepsLastPage() {
        assertEquals(1, StripPageSlice.nextPage(page = 0, pages = 3))
        assertEquals(2, StripPageSlice.nextPage(page = 1, pages = 3))
        assertEquals(2, StripPageSlice.nextPage(page = 2, pages = 3))
    }

    /** Seven chips retain their source identities across the first and second slices. */
    @Test
    fun sevenCandidatesKeepTheirIdentityOnTheSecondPage() {
        val texts = listOf("一", "二", "三", "四", "五", "六", "七")
        val sourceIds = listOf(3, -5, 9, -12, 20, 42, -77)
        val range = StripPageSlice.slice(texts.size, 5, StripPageSlice.nextPage(0, 2))
        assertEquals(listOf("六", "七"), texts.subList(range.first, range.last + 1))
        assertEquals(listOf(42, -77), sourceIds.subList(range.first, range.last + 1))
    }
    @Test
    fun changedEnginePageStartsAtFirstSliceButUnchangedDataKeepsPosition() {
        assertEquals(0, StripPageSlice.pageAfterEngineUpdate(2, arrayOf("甲", "乙"), arrayOf("丙", "丁")))
        assertEquals(2, StripPageSlice.pageAfterEngineUpdate(2, arrayOf("甲", "乙"), arrayOf("甲", "乙")))
    }
    /** capacity = 0（还没量到宽度）时返回空区间，不能除零也不能越界。 */
    @Test
    fun emptyPageCanBeCopiedIntoTheAdapter() {
        val range = StripPageSlice.slice(total = 0, capacity = 5, page = 0)
        assertEquals(0, emptyArray<String>().copyOfRange(range.first, range.last + 1).size)
        assertEquals(0, intArrayOf().copyOfRange(range.first, range.last + 1).size)
    }

    @Test
    fun zeroCapacityYieldsEmptyRange() {
        assertTrue(StripPageSlice.slice(total = 10, capacity = 0, page = 0).isEmpty())
        assertTrue(StripPageSlice.slice(total = 0, capacity = 4, page = 0).isEmpty())
        assertEquals(0, StripPageSlice.nextPage(page = 0, pages = 0))
    }

    /** 只有一页时永远停在第 0 页，分页器此时也不可点。 */
    @Test
    fun singlePageNeverAdvances() {
        assertEquals(0, StripPageSlice.nextPage(page = 0, pages = 1))
        assertEquals(0, StripPageSlice.nextPage(page = 7, pages = 1))
        // 单页的切片仍覆盖全部条目（6 条 → 下标 0..5）。
        assertEquals(5, StripPageSlice.slice(total = 6, capacity = 6, page = 0).last)
    }

    /**
     * 交付断言：按页依次取切片并首尾相接，必须逐项等于完整列表——翻页只是换窗口，
     * 不重排、不丢项、不重复。
     */
    @Test
    fun concatenatedPagesReproduceTheFullListOrder() {
        val capacity = 4
        val pages = CandidateStripPaging.pageCount(full.size, capacity)
        val rebuilt = (0 until pages).flatMap { page ->
            val range = StripPageSlice.slice(full.size, capacity, page)
            full.subList(range.first, range.last + 1)
        }
        assertEquals(full, rebuilt)
    }
}
