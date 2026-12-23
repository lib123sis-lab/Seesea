// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.fcitx.fcitx5.android.input.handwriting.HandwritingOverlayAssembly
import org.junit.Assert.*
import org.junit.Test

class CommonGlyphsTest {
    private val model = CommonGlyphs(setOf("你", "好", "他", "她"), "好", "你")

    @Test fun nearTiesNeedAgreementWithTheRunnerUp() {
        val words = listOf("日", "龘", "目")
        val alphabet = setOf("日", "曰", "目")
        assertEquals("日", CommonGlyphs(alphabet, "曰", "日", 692).merge(words).first())
        assertEquals("曰", CommonGlyphs(alphabet, "曰", "日", 693).merge(words).first())
        assertEquals("曰", CommonGlyphs(alphabet, "曰", "目", 0).merge(words).first())
    }

    @Test fun strokesDoNotOverrideClearDecoderWins() {
        fun line(x: Int, y: Int, u: Int, v: Int) =
            arrayOf(floatArrayOf(x.toFloat(), y.toFloat()), floatArrayOf(u.toFloat(), v.toFloat()))
        val stem = line(50, 0, 50, 100)
        val long = line(0, 30, 100, 30)
        val short = line(20, 60, 80, 60)
        val earth = InkEvidence.inspect(arrayOf(line(20, 30, 80, 30), stem, line(0, 100, 100, 100)))
        assertEquals("土", earth.favored)
        assertEquals("士", InkEvidence.inspect(arrayOf(long, stem, short)).favored)
        assertEquals("末", InkEvidence.inspect(arrayOf(long, short, stem,
            line(50, 60, 10, 95), line(50, 60, 92, 98))).favored)
        fun result(score: Double) = SingleGlyphDecoder.Result(listOf(SingleGlyphDecoder.Candidate("士", score),
            SingleGlyphDecoder.Candidate("土", 1.0 - score)), 0.0, 1.0)
        assertEquals("士", HandwritingDecision.choose(result(.95), null, earth, true).first().text)
        assertEquals("土", HandwritingDecision.choose(result(.51), null, earth, true).first().text)
    }

    @Test fun keepExtendedSlotsAndDisplacedCandidates() {
        assertEquals(listOf("好", "龘", "他", "你", "她"), model.merge(listOf("他", "龘", "她")))
        assertEquals(listOf("好", "你"), model.merge(listOf("好", "你")))
        for (leader in listOf("龘", "你好", "，", "𠮷")) {
            val words = listOf(leader, "他")
            assertSame(words, model.merge(words))
        }
        assertTrue(model.merge(emptyList()).isEmpty())
    }

    @Test fun missingModelNeverChangesCandidates() {
        val original = listOf(HandwritingFusion.Fused("他", 1f, 0f, .8f, .8f))
        assertSame(original, HandwritingFusion.withCommon(original, null))
        val reordered = HandwritingFusion.withCommon(original, model)
        assertSame(original.first(), reordered[1])
        assertEquals(listOf("好", "他", "你"), reordered.map { it.text })
    }

    @Test fun multiCharacterAssemblyPreservesExtension() {
        val group = listOf(HandwritingOverlayAssembly.Item("他", .9), HandwritingOverlayAssembly.Item("龘", .8))
        val ordered = HandwritingOverlayAssembly.withCommon(model, group)
        assertEquals("好", ordered.first().text)
        assertEquals("龘", ordered[1].text)
        assertEquals("好好", HandwritingOverlayAssembly.assemble(listOf(ordered, ordered)).first().text)
    }
}
