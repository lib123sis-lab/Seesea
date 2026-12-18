// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingEvalTest {
    @Test fun evalSetHasTheDocumentedComposition() {
        assertEquals(100, HandwritingEvalSet.common.size)
        assertEquals(60, HandwritingEvalSet.similar.size)
        assertEquals(40, HandwritingEvalSet.complex.size)
        assertEquals(200, HandwritingEvalSet.all.size)
        assertEquals(200, HandwritingEvalSet.all.distinct().size)
        assertTrue(HandwritingEvalSet.all.all { it.codePointCount(0, it.length) == 1 })
    }

    @Test fun sampleJsonRoundTripsThroughTheJvmReader() {
        val sample = sample()
        val decoded = HandwritingEvalSample.fromJson(sample.toJson())
        assertNotNull(decoded)
        assertEquals(sample.char, decoded!!.char)
        assertEquals(sample.codePoint, decoded.codePoint)
        assertEquals(sample.attempt, decoded.attempt)
        assertEquals(sample.density, decoded.density, 1e-6f)
        assertEquals(sample.strokes.size, decoded.strokes.size)
        sample.strokes.forEachIndexed { s, stroke ->
            assertEquals(stroke.size, decoded.strokes[s].size)
            stroke.forEachIndexed { i, point ->
                assertEquals(point[0], decoded.strokes[s][i][0], 1e-3f)
                assertEquals(point[1], decoded.strokes[s][i][1], 1e-3f)
            }
        }
        assertEquals(sample.eventTimes.map { it.toList() }, decoded.eventTimes.map { it.toList() })
    }

    @Test fun malformedSamplesAreRejected() {
        assertNull(HandwritingEvalSample.fromJson("{"))
        assertNull(HandwritingEvalSample.fromJson("""{"char":"未","codePoint":26410,"attempt":0,"density":2.75,"strokes":[[[0.0,0.0],[10.0,10.0]]]}"""))
        assertNull(HandwritingEvalSample.fromJson("""{"char":"未","codePoint":26410,"attempt":1,"density":2.75,"strokes":[[[0.0,0.0]]],"eventTimesMs":[[10,20,30]]}"""))
        assertNull(HandwritingEvalSample.fromJson("""{"char":"未末","codePoint":26410,"attempt":1,"density":2.75,"strokes":[[[0.0,0.0],[10.0,10.0]]]}"""))
    }

    @Test fun fixtureFileParsesAndRanksWithAFakeClassifier() {
        val text = javaClass.classLoader!!.getResourceAsStream("handwriting-eval/sample.json")!!
            .bufferedReader().use { it.readText() }
        val sample = HandwritingEvalSample.fromJson(text)
        assertNotNull(sample)
        val classifier = HandwritingStrokeClassifier { _, _ -> listOf("木", "未", "末") }
        assertEquals(listOf("木", "未", "末"), HandwritingEvalPipeline.candidates(sample!!, classifier))
        val metrics = HandwritingEvalMetricsCalculator.evaluate(listOf("未"), listOf(listOf("木", "未", "末")))
        assertEquals(0.0, metrics.top1, 1e-9)
        assertEquals(1.0, metrics.top5, 1e-9)
        assertEquals(2.0, metrics.meanRank, 1e-9)
    }

    @Test fun metricsUseNearestRankPercentilesAndMissingRank() {
        val metrics = HandwritingEvalMetricsCalculator.evaluate(
            listOf("未", "末", "己", "巳"),
            listOf(listOf("未"), listOf("木", "末"), listOf("己"), emptyList()),
        )
        assertEquals(4, metrics.count)
        assertEquals(0.5, metrics.top1, 1e-9)
        assertEquals(0.75, metrics.top5, 1e-9)
        assertEquals(6.25, metrics.meanRank, 1e-9)
        assertEquals(1.0, metrics.p50, 1e-9)
        assertEquals(21.0, metrics.p95, 1e-9)
        assertEquals("set,count,top1,top5,mean_rank,p50,p95,editDistance,candidateRank", HandwritingEvalMetricsCalculator.csvHeader())
        assertTrue(HandwritingEvalMetricsCalculator.csvRow("all", metrics).startsWith("all,4,0.5000,0.7500,6.2500,"))
    }

    @Test fun invalidInkYieldsNoCandidates() {
        val onePoint = HandwritingEvalSample(
            char = "未",
            codePoint = 26410,
            attempt = 1,
            density = 2.75f,
            strokes = listOf(listOf(floatArrayOf(1f, 2f))),
        )
        val classifier = HandwritingStrokeClassifier { _, _ -> listOf("未") }
        assertTrue(HandwritingEvalPipeline.candidates(onePoint, classifier).isEmpty())
    }

    private fun sample() = HandwritingEvalSample(
        char = "未",
        codePoint = 26410,
        attempt = 2,
        density = 2.75f,
        strokes = listOf(
            listOf(floatArrayOf(10f, 10f), floatArrayOf(90f, 10f)),
            listOf(floatArrayOf(50f, 20f), floatArrayOf(50f, 90f)),
        ),
        eventTimes = listOf(longArrayOf(1000L, 1016L), longArrayOf(1100L, 1124L)),
    )
}
