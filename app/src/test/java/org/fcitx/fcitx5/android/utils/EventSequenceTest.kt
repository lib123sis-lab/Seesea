// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class EventSequenceTest {

    @Test
    fun gapsAreReportedOnce() {
        val gaps = mutableListOf<Pair<Long, Long>>()
        val sequence = EventSequence { expected, actual -> gaps += expected to actual }
        sequence.next(1)
        sequence.next(2)
        sequence.next(5)
        sequence.next(6)
        assertEquals(listOf(3L to 5L), gaps)
    }

    @Test
    fun outOfOrderDoesNotMoveBaselineBackwards() {
        val gaps = mutableListOf<Pair<Long, Long>>()
        val sequence = EventSequence { expected, actual -> gaps += expected to actual }
        sequence.next(10)
        // 回退事件既不推进基线，也不应报缺口（只有「跳号向前」才算丢事件）。
        sequence.next(9)
        sequence.next(11)
        assertEquals("回退与跟进都不应产生缺口", emptyList<Pair<Long, Long>>(), gaps)
        // 基线必须还停在 11：下一个事件 13 应被报成缺 12。
        sequence.next(13)
        assertEquals(listOf(12L to 13L), gaps)
    }

    @Test
    fun resetRestartsBaseline() {
        val gaps = mutableListOf<Long>()
        val sequence = EventSequence { expected, _ -> gaps += expected }
        sequence.next(4)
        sequence.reset()
        sequence.next(100)
        assertEquals(emptyList<Long>(), gaps)
    }
}