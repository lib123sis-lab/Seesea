// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingEvalRunnerTest {
    @Test fun modelComparisonCountsFailuresForBothDecoders() {
        val samples = listOf(sample("明"), sample("日"))
        val results = listOf(listOf("明"), emptyList())
        val report = HandwritingEvalRunner.report(samples, results, 1, 0L)
        val compared = HandwritingEvalRunner.withModelScores(
            report, samples.map { it.char }, results, listOf(listOf("朋", "明"), emptyList()))
        assertEquals(2, compared.line("image")!!.count)
        assertEquals(.5, compared.line("track")!!.top1, 1e-9)
        assertEquals(.0, compared.line("image")!!.top1, 1e-9)
        assertTrue("image," in compared.csv && "track," in compared.csv)
    }


    private fun sample(char: String, attempt: Int = 1) = HandwritingEvalSample(
        char = char,
        codePoint = char.codePointAt(0),
        attempt = attempt,
        density = 2.75f,
        strokes = listOf(listOf(floatArrayOf(0f, 0f), floatArrayOf(10f, 10f))),
    )

    @Test fun subsetsFollowTheEvalSetComposition() {
        assertEquals(HandwritingEvalRunner.SUBSET_COMMON, HandwritingEvalRunner.subsetOf(HandwritingEvalSet.common.first()))
        assertEquals(HandwritingEvalRunner.SUBSET_SIMILAR, HandwritingEvalRunner.subsetOf(HandwritingEvalSet.similar.first()))
        assertEquals(HandwritingEvalRunner.SUBSET_COMPLEX, HandwritingEvalRunner.subsetOf(HandwritingEvalSet.complex.first()))
        assertEquals(HandwritingEvalRunner.SUBSET_COMPLEX, HandwritingEvalRunner.subsetOf("鑫"))
    }

    @Test fun reportKeepsEverySampleInTheDenominator() {
        val target = HandwritingEvalSet.common[0]
        val confusable = HandwritingEvalSet.similar[0]
        val samples = listOf(sample(target), sample(confusable))
        val report = HandwritingEvalRunner.report(
            samples,
            listOf(listOf(target), listOf("错", confusable)),
            failures = 0,
            startedAt = 0L,
        )
        val all = report.line(HandwritingEvalRunner.SUBSET_ALL)!!
        assertEquals(2, all.count)
        assertEquals(0.5, all.top1, 1e-9)
        assertEquals(1.0, all.top5, 1e-9)
        assertEquals(1, report.line(HandwritingEvalRunner.SUBSET_COMMON)!!.count)
        assertEquals(1, report.line(HandwritingEvalRunner.SUBSET_SIMILAR)!!.count)
        assertEquals(0, report.line(HandwritingEvalRunner.SUBSET_COMPLEX)!!.count)
    }

    @Test fun emptyRecognitionCountsAsFailureNotAsDroppedSample() {
        val samples = listOf(sample(HandwritingEvalSet.complex.first()))
        val report = HandwritingEvalRunner.report(samples, listOf(emptyList()), failures = 1, startedAt = 0L)
        assertEquals(1, report.line(HandwritingEvalRunner.SUBSET_ALL)!!.count)
        assertEquals(0.0, report.line(HandwritingEvalRunner.SUBSET_ALL)!!.top1, 1e-9)
        assertEquals(1, report.failures)
        assertTrue(report.csv.contains("failures"))
        assertTrue(report.csv.contains(",1"))
        assertTrue(report.csv.contains("editDistance"))
        assertTrue(report.csv.contains("candidateRank"))
    }

    @Test fun captureBatchSurvivesJsonRoundTrip() {
        val first = sample("未", attempt = 1)
        val second = sample("末", attempt = 2)
        val restored = HandwritingEvalSample.listFromJson(
            HandwritingEvalSample.batchToJson(listOf(first, second))
        )
        assertEquals(2, restored.size)
        assertEquals("未", restored[0].char)
        assertEquals(1, restored[0].attempt)
        assertEquals(2, restored[1].attempt)
        assertEquals(first.strokes.first().first()[0], restored[0].strokes.first().first()[0], 0f)
    }

    @Test fun evaluateCallsBackOncePerSampleEvenWhenRecognitionFails() {
        val samples = listOf(sample("未"), sample("末"))
        var finished: HandwritingEvalRunner.Report? = null
        HandwritingEvalRunner.evaluate(samples, { current, onCandidates, onFailure ->
            if (current.char == "未") onCandidates(listOf("未", "末")) else onFailure(IllegalStateException("boom"))
        }, { finished = it })
        val report = finished!!
        assertEquals(2, report.rows.first { it.first == HandwritingEvalRunner.SUBSET_ALL }.second.count)
        assertEquals(1, report.failures)
    }
}
