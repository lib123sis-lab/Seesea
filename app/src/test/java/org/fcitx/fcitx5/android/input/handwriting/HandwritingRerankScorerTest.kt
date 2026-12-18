// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingRerankScorerTest {

    @Test fun noSignalsPreservesRecognitionOrder() {
        val scored = HandwritingRerankScorer.score(listOf("未", "末", "味"), "")
        assertEquals(listOf("未", "末", "味"), scored.map { it.text })
        assertTrue(scored[0].score > scored[1].score)
    }

    @Test fun contextPredictionCanPromoteAConfusableCandidate() {
        val scored = HandwritingRerankScorer.score(
            candidates = listOf("未", "末"),
            context = "周",
            predict = { if (it == "末") 1.0 else 0.0 },
        )
        assertEquals("末", scored.first().text)
    }

    @Test fun blankContextIgnoresPrediction() {
        val scored = HandwritingRerankScorer.score(
            candidates = listOf("未", "末"),
            context = "",
            predict = { if (it == "末") 1.0 else 0.0 },
        )
        assertEquals("未", scored.first().text)
    }

    @Test fun duplicateCandidatesAreDroppedAndOrderIsDeterministic() {
        val scored = HandwritingRerankScorer.score(
            candidates = listOf("未", "未", "末", "味"),
            context = "周",
            scores = mapOf("末" to 0.4),
        )
        assertEquals(listOf("未", "末", "味"), scored.map { it.text })
        assertEquals(scored, HandwritingRerankScorer.score(listOf("未", "未", "末", "味"), "周", mapOf("末" to 0.4)))
    }
}
