// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlaySegmentationTest {
    @Test fun crossingStrokesStayTogetherUnlessTheWriterPaused() {
        val horizontal = OverlaySegmentation.Stroke(listOf(floatArrayOf(22f, 97f), floatArrayOf(60f, 97f)), 0, 180)
        val vertical = OverlaySegmentation.Stroke(listOf(floatArrayOf(41f, 87f), floatArrayOf(41f, 111f)), 255, 400)
        assertFalse(OverlaySegmentation.isBoundary(horizontal, vertical, 6f))
        assertTrue(OverlaySegmentation.isBoundary(horizontal, vertical.copy(startMs = 650, endMs = 800), 6f))
    }


    private fun stroke(x: Float, y: Float, start: Long, end: Long): OverlaySegmentation.Stroke =
        OverlaySegmentation.Stroke(listOf(floatArrayOf(x, y), floatArrayOf(x + 1f, y + 1f)), start, end)

    @Test
    fun emptyInputHasNoGroups() {
        assertTrue(OverlaySegmentation.segment(emptyList(), 100f).isEmpty())
    }

    @Test
    fun singleStrokeIsOneGroup() {
        val groups = OverlaySegmentation.segment(listOf(stroke(0f, 0f, 0, 100)), 100f)
        assertEquals(1, groups.size)
        assertEquals(1, groups[0].strokes.size)
    }

    @Test
    fun pauseExactlyAtLimitStaysInTheSameCharacter() {
        val groups = OverlaySegmentation.segment(
            listOf(stroke(0f, 0f, 0, 100), stroke(10f, 10f, 500, 600)),
            100f,
        )
        assertEquals(1, groups.size)
    }

    @Test
    fun longerPauseStartsANewCharacter() {
        val groups = OverlaySegmentation.segment(
            listOf(stroke(0f, 0f, 0, 100), stroke(10f, 10f, 501, 600)),
            100f,
        )
        assertEquals(2, groups.size)
        assertEquals(501L, groups[1].startMs)
    }

    @Test
    fun distanceExactlyAtLimitStaysInTheSameCharacter() {
        // 1.2 * 100 = 120, and the check is strict (>), so exactly 120 is still one glyph.
        val groups = OverlaySegmentation.segment(
            listOf(stroke(0f, 0f, 0, 100), stroke(121f, 1f, 110, 200)),
            100f,
        )
        assertEquals(1, groups.size)
    }

    @Test
    fun farJumpStartsANewCharacterEvenAfterAShortPause() {
        val groups = OverlaySegmentation.segment(
            listOf(stroke(0f, 0f, 0, 100), stroke(130f, 0f, 120, 200)),
            100f,
        )
        assertEquals(2, groups.size)
    }

    @Test
    fun zeroCharWidthDisablesTheDistanceSignal() {
        val groups = OverlaySegmentation.segment(
            listOf(stroke(0f, 0f, 0, 100), stroke(130f, 0f, 120, 200)),
            0f,
        )
        assertEquals(1, groups.size)
    }

    @Test
    fun chainedBoundariesProduceOneGroupPerCharacter() {
        val groups = OverlaySegmentation.segment(
            listOf(
                stroke(0f, 0f, 0, 100),
                stroke(5f, 5f, 150, 200),
                stroke(300f, 0f, 220, 300),
                stroke(600f, 0f, 320, 400),
            ),
            100f,
        )
        assertEquals(3, groups.size)
        assertEquals(listOf(2, 1, 1), groups.map { it.strokes.size })
    }

    @Test
    fun groupSpansCoverAllStrokesInOrder() {
        val strokes = listOf(stroke(0f, 0f, 0, 100), stroke(500f, 0f, 700, 900))
        val groups = OverlaySegmentation.segment(strokes, 100f)
        assertEquals(strokes, groups.flatMap { it.strokes })
        assertEquals(0L, groups[0].startMs)
        assertEquals(900L, groups[1].endMs)
    }

    @Test
    fun isBoundaryMatchesSegmentRules() {
        val previous = stroke(0f, 0f, 0, 100)
        assertFalse(OverlaySegmentation.isBoundary(previous, stroke(10f, 0f, 200, 300), 100f))
        assertTrue(OverlaySegmentation.isBoundary(previous, stroke(10f, 0f, 600, 700), 100f))
    }

    @Test
    fun characterWidthUsesTheShorterPadSide() {
        assertEquals(18f, OverlaySegmentation.characterWidth(400f, 100f), 0.001f)
        assertEquals(0f, OverlaySegmentation.characterWidth(0f, 100f), 0.001f)
    }
}
