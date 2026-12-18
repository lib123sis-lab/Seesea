/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 统一候选结构的合成规则：高分靠前、支柱可加、特例压制、坏值不扩散。 */
class CandidateFeatureScorerTest {

    private fun feature(
        word: String,
        base: Double = 1.0,
        learning: Double = 0.0,
        context: Double = 0.0,
        lm: Double = 0.0,
        pinned: Boolean = false,
        correction: Boolean = false,
    ) = CandidateFeature(
        word = word,
        code = "43943",
        source = "table",
        matchType = "exact",
        baseFreqScore = base,
        userLearningScore = learning,
        contextScore = context,
        lmScore = lm,
        isPinned = pinned,
        isCorrection = correction,
    )

    @Test
    fun pillarsAddUp() {
        assertEquals(1.0 + 0.5 + 0.25 + 0.125, CandidateFeatureScorer.total(feature("和", 1.0, 0.5, 0.25, 0.125)), 1e-9)
    }

    @Test
    fun lmScoreIsZeroUnlessProvided() {
        // D-06：神经 LM 没上线时不得暗中参与排序，默认 0 就是「无影响」。
        assertEquals(1.0, CandidateFeatureScorer.total(feature("和")), 1e-9)
    }

    @Test
    fun pinnedAlwaysWins() {
        val pinned = feature("和", base = 0.0, pinned = true)
        val strong = feature("河", base = 500.0)
        assertTrue(CandidateFeatureScorer.total(pinned) > CandidateFeatureScorer.total(strong))
    }

    @Test
    fun correctionNeverBeatsNormalCandidates() {
        val correction = feature("和", base = 1.0, correction = true)
        val normal = feature("河", base = 0.6)
        assertTrue(CandidateFeatureScorer.total(correction) < CandidateFeatureScorer.total(normal))
        assertEquals(listOf("河", "和"), CandidateFeatureScorer.rank(listOf(correction, normal)).map { it.word })
    }

    @Test
    fun nonFinitePillarIsTreatedAsZero() {
        assertEquals(1.0, CandidateFeatureScorer.total(feature("和", 1.0, Double.NaN, Double.POSITIVE_INFINITY)), 1e-9)
        assertTrue(CandidateFeatureScorer.total(feature("和", Double.NEGATIVE_INFINITY)).isFinite())
    }

    @Test
    fun duplicateWordsKeepTheHigherScore() {
        val low = feature("和谐", base = 1.0)
        val high = feature("和谐", base = 3.0)
        val ranked = CandidateFeatureScorer.rank(listOf(low, high, feature("河蟹", base = 2.0)))
        assertEquals(listOf("和谐", "河蟹"), ranked.map { it.word })
        assertEquals(3.0, CandidateFeatureScorer.total(ranked.first()), 1e-9)
    }

    @Test
    fun blankWordsAreDroppedAndOrderIsStable() {
        val ranked = CandidateFeatureScorer.rank(
            listOf(feature("  ", base = 9.0), feature("和谐", 1.0), feature("河蟹", 1.0))
        )
        assertEquals(listOf("和谐", "河蟹"), ranked.map { it.word })
    }
}
