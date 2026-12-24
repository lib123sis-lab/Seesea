// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlaySegmentationTest {
    private fun line(x: Float, y: Float, x2: Float, y2: Float, time: Long) =
        OverlaySegmentation.Stroke(listOf(floatArrayOf(x, y), floatArrayOf(x2, y2)), time, time + 100)

    @Test fun briefPauseBetweenStackedBoxesNeedsAnAlignedRoof() {
        for (scale in listOf(.5f, 1f, 3f, 6f)) {
            fun mark(x: Int, y: Int, u: Int, v: Int, at: Long) =
                line(x * scale, y * scale, u * scale, v * scale, at)
            val top = listOf(mark(10, 0, 10, 50, 0), mark(10, 0, 90, 50, 150),
                mark(10, 25, 90, 25, 300), mark(10, 50, 90, 50, 450))
            val side = mark(4, 62, 4, 119, 1020)
            val roof = mark(4, 62, 96, 63, 1190)
            fun groups(vararg more: OverlaySegmentation.Stroke) =
                OverlaySegmentation.segment(top + more, 45f * scale).size
            assertEquals(1, groups(side, roof))
            assertEquals(2, groups(side))
            assertTrue(groups(side, mark(5, 64, 32, 64, 1190)) >= 2)
            assertTrue(groups(side.copy(startMs = 1400, endMs = 1500), mark(4, 62, 96, 63, 1550)) >= 2)
        }
    }

    @Test fun stackedBarsAndSeparateSquareCharacters() {
        val bars = listOf(line(10f, 0f, 70f, 0f, 0), line(0f, 28f, 90f, 26f, 180))
        assertEquals(1, OverlaySegmentation.segment(bars, 30f).size)
        val first = listOf(line(40f, 0f, 0f, 80f, 0), line(40f, 20f, 74f, 80f, 180))
        assertEquals(2, OverlaySegmentation.segment(first + line(96f, 8f, 97f, 74f, 330), 30f).size)
    }

    @Test fun briefPauseBetweenAlignedRadicalsIsNotAWordBreak() {
        val left = listOf(line(0f, 0f, 0f, 80f, 0), line(0f, 0f, 32f, 78f, 140))
        val right = line(44f, 2f, 43f, 82f, 705)
        assertEquals(1, OverlaySegmentation.segment(left + right, 40f).size)
        assertEquals(2, OverlaySegmentation.segment(left + right.copy(startMs = 1110, endMs = 1220), 40f).size)
    }

    @Test fun shortRadicalBarNeedsAnAlignedStemAfterAHesitation() {
        for (scale in listOf(.5f, 1f, 3f, 6f)) {
            fun mark(x: Int, y: Int, u: Int, v: Int, time: Long) =
                line(x * scale, y * scale, u * scale, v * scale, time)
            val left = listOf(mark(30, 0, 0, 45, 0), mark(15, 25, 15, 100, 145))
            val bar = mark(40, 32, 94, 30, 720)
            val stem = mark(67, 3, 67, 99, 895)
            fun split(vararg other: OverlaySegmentation.Stroke) =
                OverlaySegmentation.segment(left + other, 40f * scale)
            assertEquals(1, split(bar, stem).size)
            assertEquals(2, split(bar).size)
            assertTrue(split(bar, stem.copy(startMs = 1160, endMs = 1260)).size >= 2)
            assertTrue(split(bar, mark(115, 0, 115, 90, 900)).size >= 2)
            assertTrue(split(mark(80, 32, 136, 30, 720), mark(106, 0, 106, 98, 895)).size >= 2)
        }
    }

    @Test fun fastNeighborsWithShortPenLiftAndAnAlignedGap() {
        fun glyph(x: Float, time: Long) = listOf(line(x, 0f, x, 40f, time),
            line(x, 40f, x + 40f, 40f, time + 120))
        val ink = glyph(0f, 0) + glyph(61f, 240) + glyph(122f, 480)
        val groups = OverlaySegmentation.segment(ink, 40f)
        assertEquals(listOf(2, 2, 2), groups.map { it.strokes.size })
        assertEquals(ink, groups.flatMap { it.strokes })
        assertEquals(500L, OverlaySegmentation.pauseMs(listOf(ink[0], ink[1].copy(startMs = 200, endMs = 300),
            ink[2].copy(startMs = 400, endMs = 1150))))
    }

    @Test fun tallRadicalAndReturnToTopAreOneCharacter() {
        val left = line(12f, 10f, 12f, 102f, 0)
        val right = line(34f, 12f, 96f, 12f, 160)
        assertEquals(1, OverlaySegmentation.segment(listOf(left, right), 40f).size)
    }

    @Test fun enclosureAndDelayedInnerStrokeStayTogether() {
        val box = listOf(line(0f, 0f, 0f, 80f, 0), line(0f, 0f, 75f, 80f, 140))
        assertEquals(1, OverlaySegmentation.segment(box + line(16f, 18f, 54f, 18f, 695), 40f).size)
        assertEquals(2, OverlaySegmentation.segment(box + line(16f, 18f, 54f, 18f, 1050), 40f).size)
    }

    @Test fun neighboringCompleteCharactersRemainSeparate() {
        val strokes = listOf(line(0f, 0f, 78f, 80f, 0), line(95f, 0f, 170f, 80f, 150))
        assertEquals(2, OverlaySegmentation.segment(strokes, 40f).size)
    }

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
