// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.input.handwriting.offline.InkGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HandwritingPreprocessTest {
    @Test fun sharpHookSurvivesSmoothing() {
        val hook = listOf(floatArrayOf(0f, 0f), floatArrayOf(0f, 10f), floatArrayOf(-2f, 7f))
        assertTrue(HandwritingPreprocess.smooth(listOf(hook)).single()[1].contentEquals(hook[1]))
    }


    @Test fun jitterIsReducedByMidpointSmoothing() {
        val jittery = listOf(
            listOf(
                floatArrayOf(0f, 0f), floatArrayOf(1f, 5f), floatArrayOf(2f, 0f),
                floatArrayOf(3f, 5f), floatArrayOf(4f, 0f),
            )
        )
        fun curvature(points: List<FloatArray>): Float =
            (1 until points.lastIndex).fold(0f) { acc, i ->
                acc + abs(points[i - 1][1] - 2f * points[i][1] + points[i + 1][1])
            }
        val smoothed = HandwritingPreprocess.smooth(jittery).single()
        assertTrue(curvature(smoothed) < curvature(jittery.single()))
        assertEquals(listOf(0f, 0f), smoothed.first().toList())
        assertEquals(listOf(4f, 0f), smoothed.last().toList())
    }

    @Test fun brokenStrokesStaySeparateAndTinyFragmentsAreDropped() {
        val strokes = listOf(
            listOf(floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(2f, 0f)),
            listOf(floatArrayOf(5f, 5f)),
            listOf(floatArrayOf(10f, 0f), floatArrayOf(11f, 0f), floatArrayOf(12f, 0f)),
        )
        val filtered = HandwritingPreprocess.filterOutliers(strokes)
        assertEquals(2, filtered.size)
        assertEquals(3, filtered[0].size)
        assertEquals(3, filtered[1].size)
    }

    @Test fun overlongStrokeIsCappedButKeepsItsEndpoints() {
        val long = (0..5000).map { floatArrayOf(it.toFloat(), 0f) }
        val resampled = HandwritingPreprocess.resample(listOf(long)).single()
        assertTrue(resampled.size <= HandwritingPreprocess.MAX_POINTS_PER_STROKE)
        assertTrue(resampled.size >= 2)
        assertEquals(0f, resampled.first()[0], 0.001f)
        assertEquals(5000f, resampled.last()[0], 0.001f)
    }

    @Test fun resamplingAtCapacityPreservesExactPenLift() {
        val end = floatArrayOf(602f, 0f)
        val raw = listOf(listOf(floatArrayOf(0f, 0f), end))
        val sampled = HandwritingPreprocess.resample(raw).single()
        assertEquals(HandwritingPreprocess.MAX_POINTS_PER_STROKE, sampled.size)
        assertEquals(end.toList(), sampled.last().toList())
        assertEquals(2, HandwritingPreprocess.resample(raw, maxPoints = 2).single().size)
    }

    @Test fun completedDotSurvivesAmongStrokesButTapOnlyInputIsIgnored() {
        val line = listOf(floatArrayOf(2f, 2f), floatArrayOf(70f, 2f))
        val dot = listOf(floatArrayOf(40f, 40f), floatArrayOf(40f, 40f))
        val mixed = HandwritingPreprocess.preprocess(listOf(line, dot, line))
        assertEquals(3, mixed.size)
        assertEquals(dot.first().toList(), mixed[1].single().toList())
        assertTrue(HandwritingPreprocess.preprocess(listOf(dot, dot)).isEmpty())
        assertEquals(1, HandwritingPreprocess.preprocess(listOf(line, listOf(dot.first(), floatArrayOf(Float.NaN, 0f)))).size)
    }

    @Test fun emptyOrDegenerateInputStaysEmpty() {
        assertTrue(HandwritingPreprocess.preprocess(emptyList()).isEmpty())
        assertTrue(HandwritingPreprocess.preprocess(listOf(emptyList(), listOf(floatArrayOf(1f, 1f)))).isEmpty())
    }

    /**
     * H4 regression guard: cleaning must not rescale. The offline recogniser normalises the ink
     * itself and rejects anything whose longest side is below 3 units, so a pre-normalised trace
     * fails with "Write a larger glyph".
     */
    @Test fun preprocessingKeepsPadScaleSoTheRecognizerCanNormalize() {
        val raw = listOf(
            (0..40).map { floatArrayOf(it * 1.5f, if (it % 2 == 0) 0f else 9f) },
            listOf(floatArrayOf(70f, 70f)),
        )
        val processed = HandwritingPreprocess.preprocess(raw)
        assertEquals(1, processed.size)
        assertTrue(processed.single().size != raw.first().size)
        // dp units survive: a normalised trace would end up inside [-1, 1].
        assertTrue("cleaning must keep dp units", processed.single().maxOf { it[0] } > 10f)
        assertTrue("cleaning must keep dp units", processed.single().maxOf { abs(it[1]) } > 1f)
        val ink: List<Array<FloatArray>> = processed.map { it.toTypedArray() }
        val normalized = InkGeometry.normalize(ink)
        for (stroke in normalized) for (point in stroke) {
            assertTrue("normalised x out of range", point[0] in 0f..1f)
            assertTrue("normalised y out of range", point[1] in 0f..1f)
        }
    }

    @Test fun preNormalizedInkIsRejectedByTheRecognizer() {
        val raw = listOf(
            (0..40).map { floatArrayOf(it * 1.5f, if (it % 2 == 0) 0f else 9f) },
        )
        val scaled = HandwritingPreprocess.normalize(raw)
        assertEquals(2f, scaled.single().maxOf { it[0] } - scaled.single().minOf { it[0] }, 0.001f)
        val error = runCatching { InkGeometry.normalize(scaled.map { it.toTypedArray() }) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertEquals("Write a larger glyph", error?.message)
    }

    @Test fun normalizationFitsTheLongestSideAndPreservesAspect() {
        val strokes = listOf(listOf(floatArrayOf(0f, 0f), floatArrayOf(4f, 2f)))
        val normalized = HandwritingPreprocess.normalize(strokes).single()
        val xs = normalized.map { it[0] }
        val ys = normalized.map { it[1] }
        assertEquals(2f, xs.maxOrNull()!! - xs.minOrNull()!!, 0.001f)
        assertEquals(1f, ys.maxOrNull()!! - ys.minOrNull()!!, 0.001f)
    }

    /**
     * H4 regression guard for the exact failure: the offline recogniser rejects ink whose longest
     * side is below 3 units ("Write a larger glyph"), so cleaning must never shrink the trace
     * towards that floor. Both a pad-sized glyph and one that only just clears it are checked.
     */
    @Test fun preprocessingKeepsTheLongestSideAboveTheRecognizerFloor() {
        fun extent(strokes: List<List<FloatArray>>): Float {
            val points = strokes.flatten()
            if (points.isEmpty()) return 0f
            val width = points.maxOf { it[0] } - points.minOf { it[0] }
            val height = points.maxOf { it[1] } - points.minOf { it[1] }
            return maxOf(width, height)
        }
        val padSized = listOf((0..20).map { floatArrayOf(it * 5f, if (it % 2 == 0) 0f else 12f) })
        assertTrue(
            "a pad-sized glyph must keep a recognisable extent",
            extent(HandwritingPreprocess.preprocess(padSized)) >= 3f
        )
        // Extent 5 already clears the floor; rescaling to 2 was what broke H4.
        val barelyClears = listOf(
            listOf(floatArrayOf(0f, 0f), floatArrayOf(3.6f, 0f), floatArrayOf(3.6f, 5f)),
        )
        assertTrue(
            "a glyph that just clears the floor must not be shrunk",
            extent(HandwritingPreprocess.preprocess(barelyClears)) >= 3f
        )
    }
}
