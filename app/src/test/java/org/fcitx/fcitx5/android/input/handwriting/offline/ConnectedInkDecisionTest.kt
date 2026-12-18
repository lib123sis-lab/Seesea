// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.*
import org.junit.Test

class ConnectedInkDecisionTest {
    private fun view(word: String, probability: Double) = SingleGlyphDecoder.Result(
        listOf(SingleGlyphDecoder.Candidate(word, probability)), 0.0, probability
    )

    @Test fun weakCrossedStrokeNeedsAgreementButCleanStrokeDoesNot() {
        val trace = arrayOf(
            floatArrayOf(0f, 0f), floatArrayOf(1f, 1f), floatArrayOf(1f, 0f),
            floatArrayOf(0f, 1f), floatArrayOf(.5f, 0f), floatArrayOf(.5f, 1f)
        )
        val crossed = InkEvidence.inspect(arrayOf(trace))
        val ordinary = InkEvidence.inspect(arrayOf(trace.take(2).toTypedArray()))
        val a = view("文", .45)
        val b = view("又", .4)
        assertTrue(HandwritingDecision.choose(a, b, crossed, true).isEmpty())
        assertEquals("文", HandwritingDecision.choose(a, a, crossed, true).first().text)
        assertEquals("文", HandwritingDecision.choose(a, b, ordinary, true).first().text)
        assertEquals("文", HandwritingDecision.choose(view("文", .95), null, crossed, true).first().text)
    }
}
