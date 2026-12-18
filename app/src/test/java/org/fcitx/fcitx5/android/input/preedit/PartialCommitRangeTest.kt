/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「陈隆只出隆」：第二个词上屏时，适配层记录的 composing 区间已经过期，仍按旧起点替换会把上一词
 * 连同 remainder 一起吞掉。这里把区间决策钉死：自己落座的 remainder 优先，其次看光标是否在区间内。
 */
class PartialCommitRangeTest {

    @Test
    fun `no composition inserts at the cached cursor`() {
        val d = PartialCommitRange.resolve(
            composingStart = 0, composingLength = 0, hasComposition = false,
            selectionLatestStart = 3
        )
        assertEquals(3, d.start)
        assertFalse(d.stale)
        assertFalse(d.tracked)
    }

    @Test
    fun `cursor inside the composing span keeps the span start`() {
        val d = PartialCommitRange.resolve(
            composingStart = 4, composingLength = 4, hasComposition = true,
            selectionLatestStart = 8
        )
        assertEquals(4, d.start)
        assertFalse(d.stale)
    }

    @Test
    fun `chen long regression - tracked remainder wins over a stale composing start`() {
        // 第一词「陈」上屏后，remainder `long` 落在 [1,5)；缓存 composing 仍是 [0,4)。
        // 旧代码用 0 替换 -> 「陈lon」被抹成「隆」。
        val d = PartialCommitRange.resolve(
            composingStart = 0, composingLength = 4, hasComposition = true,
            selectionLatestStart = 0,
            trackedRemainderStart = 1, trackedRemainder = "long",
            committedComposition = "long"
        )
        assertEquals(1, d.start)
        assertTrue(d.tracked)
        assertFalse(d.stale)
    }

    @Test
    fun `tracked remainder is ignored when the composition moved on`() {
        // 用户又敲了字母，composition 不再等于上次落座的 remainder -> 不能再用旧区间。
        val d = PartialCommitRange.resolve(
            composingStart = 0, composingLength = 7, hasComposition = true,
            selectionLatestStart = 7,
            trackedRemainderStart = 1, trackedRemainder = "long",
            committedComposition = "longer"
        )
        assertFalse(d.tracked)
        assertEquals(0, d.start)
    }

    @Test
    fun `stale composing span falls back to the cursor`() {
        val d = PartialCommitRange.resolve(
            composingStart = 0, composingLength = 4, hasComposition = true,
            selectionLatestStart = 9
        )
        assertEquals(9, d.start)
        assertTrue(d.stale)
    }

    @Test
    fun `cursor before the span is stale too`() {
        val d = PartialCommitRange.resolve(
            composingStart = 6, composingLength = 2, hasComposition = true,
            selectionLatestStart = 2
        )
        assertEquals(2, d.start)
        assertTrue(d.stale)
    }

    @Test
    fun `cursor at the end of the span is not stale`() {
        val d = PartialCommitRange.resolve(
            composingStart = 1, composingLength = 4, hasComposition = true,
            selectionLatestStart = 5
        )
        assertEquals(1, d.start)
        assertFalse(d.stale)
    }
}
