// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingDecision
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

    @Test fun weakGlyphDoesNotLetContextReplaceAClearNeighbour() {
        val strong = listOf(item("我", .96), item("余", .60))
        val weak = listOf(item("来", .45))
        for (groups in listOf(listOf(strong, weak), listOf(weak, strong),
            listOf(strong, weak, listOf(item("了", .8))))) {
            val result = HandwritingOverlayAssembly.assemble(groups, pairSupport = { a, b ->
                if ("余" in a + b) 1.0 else 0.0
            })
            assertTrue("我" in result.first().text)
            assertTrue("余" in result.last().text)
        }
    }

    @Test fun repeatedPairsAreScoredOnceAndOnlyForCloseGlyphs() {
        val group = listOf(item("人", .9), item("入", .89), item("八", .1))
        val seen = mutableSetOf<String>()
        val result = HandwritingOverlayAssembly.assemble(List(4) { group }, pairSupport = { a, b ->
            assertTrue(seen.add(a + b))
            if (a + b == "人人") 1.0 else Double.NaN
        })
        assertEquals(4, seen.size)
        assertEquals(item("人人人人", .9), result.first())
    }

    @Test fun onlyRecoverUncertainSinglesForUsableStrokes() {
        fun glyph(text: String, p: Double) = HandwritingDecision.sequence(text, 0.0, p)
        val spare = listOf(glyph("𠮷", .4))
        val invalid = listOf(glyph("你好", .7), glyph("我", Double.NaN))
        assertEquals(listOf(item("𠮷", .4)), HandwritingOverlayAssembly.singles(invalid, spare, false))
        assertTrue(HandwritingOverlayAssembly.singles(invalid, spare, true).isEmpty())
        assertEquals(listOf(item("好", .9)),
            HandwritingOverlayAssembly.singles(listOf(glyph("好", .9)), spare, false))
    }
}
