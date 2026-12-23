// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingOverlayAssemblyTest {
    private fun item(text: String, confidence: Double) = HandwritingOverlayAssembly.Item(text, confidence)

    @Test fun contextResolvesSmallDifferencesButPreservesClearInkAndConfidence() {
        fun best(score: Double) = HandwritingOverlayAssembly.assemble(
            listOf(listOf(item("泥", .9), item("你", score)), listOf(item("好", .95))),
            pairSupport = { a, b -> if (a + b == "你好") 1.0 else 0.0 }).first()
        assertEquals(item("你好", .89), best(.89))
        assertEquals(item("泥好", .9), best(.83))
    }

    @Test fun weakSuffixDoesNotReorderTheRecognizedPrefix() {
        val out = HandwritingOverlayAssembly.assemble(
            listOf(listOf(item("我", 0.96), item("余", 0.60)), listOf(item("来", 0.45)), listOf(item("了", 0.8)))
        )
        assertEquals(listOf("我来了", "余来了"), out.map { it.text })
    }

    @Test
    fun aSingleGroupKeepsItsCandidates() {
        val out = HandwritingOverlayAssembly.assemble(listOf(listOf(item("你", 0.9), item("尼", 0.4))))
        assertEquals(listOf("你", "尼"), out.map { it.text })
    }

    @Test
    fun groupsAreJoinedIntoPhraseCandidates() {
        val out = HandwritingOverlayAssembly.assemble(
            listOf(listOf(item("你", 0.9)), listOf(item("好", 0.8), item("号", 0.5))),
        )
        assertEquals(listOf("你好", "你号"), out.map { it.text })
    }

    @Test
    fun confidenceOfAPhraseIsItsWeakestLink() {
        val out = HandwritingOverlayAssembly.assemble(
            listOf(listOf(item("你", 0.9)), listOf(item("好", 0.8), item("号", 0.5))),
        )
        assertEquals(0.8, out.first().confidence, 1e-9)
        assertEquals(0.5, out.last().confidence, 1e-9)
    }

    @Test
    fun theCrossProductIsCappedByGroupAndTotalLimits() {
        val wide = (1..20).map { item("甲$it", 1.0 - it * 0.01) }
        val single = HandwritingOverlayAssembly.assemble(listOf(listOf(item("你", 0.9)), wide))
        assertEquals(HandwritingOverlayAssembly.GROUP_CANDIDATES, single.size)
        val triple = HandwritingOverlayAssembly.assemble(listOf(wide, wide, wide))
        assertEquals(HandwritingOverlayAssembly.LIMIT, triple.size)
        assertTrue(triple.all { it.text.length == 6 })
    }

    @Test
    fun aGroupWithoutCandidatesSuppressesEveryPhrase() {
        assertTrue(HandwritingOverlayAssembly.assemble(listOf(listOf(item("你", 0.9)), emptyList())).isEmpty())
        assertTrue(HandwritingOverlayAssembly.assemble(emptyList()).isEmpty())
        assertTrue(HandwritingOverlayAssembly.assemble(listOf(listOf(item("你", 0.9)), listOf(item("", 0.9)))).isEmpty())
    }

    @Test
    fun duplicatesCollapseToTheHighestConfidence() {
        val out = HandwritingOverlayAssembly.assemble(
            listOf(listOf(item("你", 0.9)), listOf(item("好", 0.8), item("好", 0.7))),
        )
        assertEquals(1, out.size)
        assertEquals(0.8, out.first().confidence, 1e-9)
    }
}
