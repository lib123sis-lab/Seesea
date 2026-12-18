// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingOverlayTest {

    private fun chips(vararg results: Pair<String, Float>) =
        HandwritingOverlay.chips(results.toList())

    @Test
    fun emptyResultsProduceNoChips() {
        assertTrue(HandwritingOverlay.chips(emptyList()).isEmpty())
    }

    @Test
    fun resultsBelowMinScoreAreDropped() {
        assertTrue(chips("你" to 0.54f, "好" to 0.0f, "吗" to -1f).isEmpty())
    }

    @Test
    fun scoreExactlyAtMinScoreIsKept() {
        val out = chips("你" to HandwritingOverlay.MIN_SCORE)
        assertEquals(listOf("你"), out.map { it.text })
    }

    @Test
    fun higherScoresComeFirst() {
        val out = chips("低" to 0.6f, "高" to 0.95f, "中" to 0.8f)
        assertEquals(listOf("高", "中", "低"), out.map { it.text })
        assertEquals(listOf(0.95f, 0.8f, 0.6f), out.map { it.score })
    }

    @Test
    fun duplicateTextKeepsItsHighestScore() {
        val out = chips("你" to 0.6f, "你" to 0.9f, "好" to 0.7f)
        assertEquals(listOf("你", "好"), out.map { it.text })
        assertEquals(0.9f, out.first().score, 0f)
    }

    @Test
    fun duplicateTextDoesNotConsumeOneOfTheSlots() {
        // 三个名额必须留给三个不同的字，重复的「你」不能在截断前占位。
        val out = chips(
            "你" to 0.95f, "你" to 0.9f, "好" to 0.8f, "吗" to 0.7f, "的" to 0.6f,
        )
        assertEquals(listOf("你", "好", "吗"), out.map { it.text })
    }

    @Test
    fun chipsAreTruncatedToMaxOverlay() {
        val out = chips("一" to 0.9f, "二" to 0.85f, "三" to 0.8f, "四" to 0.75f, "五" to 0.7f)
        assertEquals(HandwritingOverlay.MAX_OVERLAY, out.size)
        assertEquals(listOf("一", "二", "三"), out.map { it.text })
    }

    @Test
    fun singleCharacterWinsAtEqualScore() {
        val out = chips("你好" to 0.8f, "我" to 0.8f)
        assertEquals(listOf("我", "你好"), out.map { it.text })
    }

    @Test
    fun singleCharacterPriorityOnlyBreaksScoreTies() {
        val out = chips("我" to 0.7f, "你好" to 0.9f)
        assertEquals(listOf("你好", "我"), out.map { it.text })
    }

    @Test
    fun equalScoreEqualLengthKeepsInputOrder() {
        val out = chips("你好" to 0.8f, "你们" to 0.8f, "你的" to 0.8f)
        assertEquals(listOf("你好", "你们", "你的"), out.map { it.text })
    }

    @Test
    fun blankTextIsDropped() {
        assertTrue(chips("" to 0.99f, "   " to 0.98f, "\n\t" to 0.97f).isEmpty())
    }

    @Test
    fun textIsTrimmedAndWhitespaceDuplicatesMerge() {
        val out = chips(" 你 " to 0.7f, "你" to 0.9f, "好" to 0.8f)
        assertEquals(listOf("你", "好"), out.map { it.text })
        assertEquals(0.9f, out.first().score, 0f)
    }

    @Test
    fun nanScoreIsDropped() {
        assertTrue(chips("你" to Float.NaN).isEmpty())
    }

    @Test
    fun everyChipIsStrokeDerived() {
        val out = chips("你" to 0.9f, "好" to 0.8f)
        assertTrue(out.isNotEmpty())
        assertTrue(out.all { it.fromStroke })
    }

    @Test
    fun scoreAndTextAreCarriedOntoTheChip() {
        val out = chips("手写" to 0.77f)
        assertEquals(1, out.size)
        assertEquals("手写", out[0].text)
        assertEquals(0.77f, out[0].score, 0f)
    }
}
