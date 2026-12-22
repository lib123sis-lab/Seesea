// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingFusionTest {
    @Test fun structuralVoteOnlyBreaksCloseTiesWithinTheDetectedPair() {
        val evidence = InkEvidence.inspect(arrayOf(
            arrayOf(floatArrayOf(50f, 0f), floatArrayOf(0f, 100f)),
            arrayOf(floatArrayOf(40f, 20f), floatArrayOf(100f, 100f))))
        val decoded = SingleGlyphDecoder.Result(listOf(SingleGlyphDecoder.Candidate("入", .51),
            SingleGlyphDecoder.Candidate("人", .49)), 0.0, 1.0)
        val candidates = HandwritingDecision.choose(decoded, null, evidence, true)
        val base = listOf(HandwritingFusion.Fused("入", .52f, .51f, .52f, .52f),
            HandwritingFusion.Fused("人", .48f, .49f, .48f, .48f))
        assertEquals(base.reversed(), HandwritingFusion.refine(base, candidates, false, false))
        val unrelated = listOf(base.first().copy(text = "八"), base.last())
        assertEquals(unrelated, HandwritingFusion.refine(unrelated, candidates, false, false))
    }

    @Test fun joinedInkBreaksOnlyCloseTiesWithStrongRasterSupport() {
        val straight = Array(24) { floatArrayOf(it.toFloat(), 0f) }
        val joined = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(20f, 0f),
            floatArrayOf(20f, 20f), floatArrayOf(0f, 20f))
        assertFalse(HandwritingFusion.connected(listOf(straight)))
        assertTrue(HandwritingFusion.connected(listOf(straight, joined)))
        val base = listOf(HandwritingFusion.Fused("日", .92f, .01f, .51f, .51f),
            HandwritingFusion.Fused("目", .08f, .99f, .49f, .49f))
        fun ordered(probability: Double, suspect: Boolean = false) = HandwritingFusion.refine(
            base, listOf(HandwritingDecision.sequence("目", probability, probability)), true, suspect)
        assertEquals(base.reversed(), ordered(.95))
        assertEquals(base, ordered(.7))
        assertEquals(base, ordered(.95, true))
    }

    @Test fun fullTrackPageStillOffersRareRasterGlyphsWithoutChangingTheFront() {
        val tracks = List(16) { HandwritingFusion.Track(('一' + it).toString(), -it.toFloat()) }
        val fused = HandwritingFusion.fuse(tracks + HandwritingFusion.Track("错", Float.NaN),
            image("误" to Float.POSITIVE_INFINITY), limit = 16)
        val extra = listOf("𠮷", "㐂", "㿽").map { HandwritingDecision.sequence(it, 0.1, 0.08) }
        val result = HandwritingFusion.scrollableWords(fused, extra, false)
        assertEquals(tracks.take(14).map { it.text } + listOf("𠮷", "㐂"), result)
        assertEquals(tracks.map { it.text }, HandwritingFusion.scrollableWords(fused, extra, true))
    }

    @Test fun lateRasterLeaderCanMoveOnlyBeforeInteraction() {
        val track = listOf("吉", "告")
        val raster = listOf("𠮷", "吉")
        assertEquals(raster, HandwritingFusion.keyboardUpdate(track, raster, false))
        assertEquals(track + "𠮷", HandwritingFusion.keyboardUpdate(track, raster, true))
    }

    @Test fun scrollingStripKeepsItsTargetsAndAddsDistinctChoicesWithinBudget() {
        val track = List(10) { it.toString() }
        val late = List(16) { (it + 8).toString() }
        assertEquals(List(16) { it.toString() }, HandwritingFusion.keyboardUpdate(track, late, true))
    }


    private fun track(vararg pairs: Pair<String, Float>) =
        pairs.map { HandwritingFusion.Track(it.first, it.second) }

    private fun image(vararg pairs: Pair<String, Float>) =
        pairs.map { HandwritingFusion.Image(it.first, it.second) }

    @Test
    fun rasterOnlyGlyphCannotOverrideDecisiveStrokeEvidence() {
        val ambiguous = track("明" to .334f, "佻" to -.604f)
        val clear = track("鲧" to .903f, "鲤" to -.534f)
        val rare = image("玥" to .951f)
        assertTrue(HandwritingFusion.canPromoteRaster(ambiguous, rare))
        assertFalse(HandwritingFusion.canPromoteRaster(clear, image("蘇" to .943f)))
        assertFalse(HandwritingFusion.canPromoteRaster(ambiguous, image("玥" to .89f)))
        assertFalse(HandwritingFusion.canPromoteRaster(ambiguous, image("?" to .99f)))
        assertFalse(HandwritingFusion.canPromoteRaster(ambiguous.take(1), rare))
    }

    @Test
    fun scrollingStripRetainsAdditionalGlyphsWithoutChangingTheHead() {
        val track = (0..18).map { HandwritingFusion.Track((0x4E00 + it).toChar().toString(), 1f - it / 20f) }
        val base = HandwritingFusion.fuse(track, emptyList())
        val extended = HandwritingFusion.fuse(track, emptyList(), limit = HandwritingFusion.SCROLLABLE_LIMIT)
        assertEquals(base, extended.take(base.size))
        assertEquals(16, extended.size)
    }

    @Test
    fun softmaxIsStableAndNormalized() {
        val probabilities = HandwritingFusion.softmax(listOf(1f, 2f, 3f))
        assertEquals(1.0, probabilities.sumOf { it.toDouble() }, 1e-6)
        assertTrue(probabilities[2] > probabilities[1])
        assertTrue(probabilities[1] > probabilities[0])
    }

    @Test
    fun softmaxFallsBackToUniformForDegenerateInput() {
        assertEquals(listOf(0.5f, 0.5f), HandwritingFusion.softmax(listOf(0f, 0f)))
        assertTrue(HandwritingFusion.softmax(emptyList()).isEmpty())
    }

    @Test
    fun fusionWeightsThePathProbabilities() {
        val fused = HandwritingFusion.fuse(
            track("门" to 10f),
            image("门" to 0.9f),
        )
        assertEquals(1.0, fused.single().fused.toDouble(), 1e-6)
        assertEquals(1.0, fused.single().share.toDouble(), 1e-6)
    }

    @Test
    fun missingPathContributesZeroInsteadOfBreaking() {
        val onlyTrack = HandwritingFusion.fuse(track("门" to 4f, "们" to 2f), emptyList())
        assertEquals("门", onlyTrack.first().text)
        assertEquals(1.0, onlyTrack.first().track.toDouble(), 1e-3)
        assertEquals(0.0, onlyTrack.first().image.toDouble(), 1e-6)

        val onlyImage = HandwritingFusion.fuse(emptyList(), image("们" to 0.8f, "门" to 0.2f))
        assertEquals("们", onlyImage.first().text)
        assertEquals(0.0, onlyImage.first().track.toDouble(), 1e-6)
        assertEquals(0.8, onlyImage.first().image.toDouble(), 1e-6)
    }

    @Test
    fun agreedCandidateOutranksBothDisagreements() {
        val fused = HandwritingFusion.fuse(
            track("门" to 5f, "们" to 4f, "问" to 3f),
            image("门" to 0.6f, "们" to 0.3f, "问" to 0.1f),
        )
        assertEquals("门", fused.first().text)
    }

    @Test
    fun keepsAtMostTenCandidatesAndDeduplicates() {
        val many = (1..30).map { "字$it" to (30f - it) }
        val fused = HandwritingFusion.fuse(track(*many.toTypedArray()), image("字1" to 0.5f))
        assertEquals(HandwritingFusion.LIMIT, fused.size)
        assertEquals(1, fused.count { it.text == "字1" })
    }

    @Test
    fun escalationGateUsesShareThresholds() {
        assertTrue(HandwritingFusion.shouldEscalate(emptyList(), shapeLike = false))

        val confident = HandwritingFusion.fuse(track("门" to 1f), image("门" to 0.9f))
        assertFalse(HandwritingFusion.shouldEscalate(confident, shapeLike = false))

        val low = HandwritingFusion.fuse(
            track("门" to 1f, "们" to 0.9f, "问" to 0.8f),
            image("们" to 0.4f, "门" to 0.35f, "问" to 0.25f),
        )
        assertTrue(HandwritingFusion.shouldEscalate(low, shapeLike = false))
    }

    @Test
    fun rasterOnlyAlternativesStayBehindExistingChoicesAndRequireUsableInk() {
        val fused = HandwritingFusion.fuse(track("吉" to 1f), emptyList())
        val extra = listOf("吉", "喆", "喆", "吉吉", "?", "玥").map {
            HandwritingDecision.sequence(it, 0.1, 0.08)
        } + HandwritingDecision.sequence("人", 0.01, 0.001)
        assertEquals(listOf("吉", "喆", "玥"), HandwritingFusion.scrollableWords(fused, extra, false))
        assertEquals(listOf("吉"), HandwritingFusion.scrollableWords(fused, extra, true))
        assertTrue(HandwritingFusion.scrollableWords(emptyList(), extra, false).isEmpty())
    }

    @Test
    fun imagePathOnlyAcceptsSingleCodePointsWithCtcProbability() {
        val candidates = listOf(
            HandwritingDecision.sequence("门", 3.0, 0.7),
            HandwritingDecision.sequence("我们", 2.0, 0.2),
            HandwritingDecision.strokeModel("们", 1.5),
        )
        assertEquals(listOf("门"), HandwritingFusion.image(candidates).map { it.text })
    }
}
