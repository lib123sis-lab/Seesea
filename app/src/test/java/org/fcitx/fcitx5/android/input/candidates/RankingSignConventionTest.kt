/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.ranking.DefaultCandidateRanker
import org.fcitx.fcitx5.android.data.ranking.SyllableAligner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sign conventions of the whole candidate pipeline, pinned as behaviour.
 *
 * Every layer in this chain ranks "higher is better": [org.fcitx.fcitx5.android.input.candidates
 * .NineKeyRanking] sorts by descending score, [CandidateLayers.merge] sorts layers with
 * `thenByDescending { score }`, and the 26-key `composedRanker` adds bonuses / subtracts penalties.
 *
 * That convention has already been broken once — `HorizontalCandidateComponent` subtracted the
 * coherence and cache bonuses and added the exact-reading miss penalty, so the best word lost
 * (`061837be6`). These tests fail loudly if any constant flips back to "lower is better".
 */
class RankingSignConventionTest {

    @Test
    fun penaltiesAreStoredAsNegativeConstants() {
        // Both are summed, so they must already carry the sign.
        assertTrue(
            "NineKeyRanking.Weights.FUZZY_PENALTY must be negative",
            NineKeyRanking.Weights.FUZZY_PENALTY < 0.0,
        )
        assertTrue(
            "NineKeyFuzzy.PENALTY must be negative",
            NineKeyFuzzy.PENALTY < 0.0,
        )
    }

    @Test
    fun fuzzyCandidateNeverOutranksTheExactOne() {
        val exact = NineKeyRanking.score(1.0, NineKeyRanking.Source.EXACT)
        val fuzzy = NineKeyRanking.score(1.0, NineKeyRanking.Source.FUZZY)
        assertTrue("fuzzy=$fuzzy exact=$exact", fuzzy < exact)
        // The fuzzy penalty is linear: it can sink a weak candidate below zero.
        assertTrue(fuzzy < 1.0)
    }

    @Test
    fun compositeConstantsAreMagnitudesAndTheComposerSubtractsThem() {
        // The public constants are magnitudes; compose() decides the sign.
        assertTrue(CompositeCandidateScore.COHERENCE_WEIGHT >= 0.0)
        assertTrue(CompositeCandidateScore.EXACT_READING_MISS_PENALTY >= 0.0)
        assertTrue(CompositeCandidateScore.SINGLE_SYLLABLE_CHAR_BONUS >= 0.0)
        assertTrue(CompositeCandidateScore.SINGLE_SYLLABLE_WORD_PENALTY >= 0.0)
        val matched = CompositeCandidateScore.compose(
            base = 10.0,
            preeditLength = 5,
            textLength = 2,
            coherence = 0.0,
            adaptiveBonus = 0.0,
            exactReading = true,
            singleSyllableInput = false,
        )
        val missed = CompositeCandidateScore.compose(
            base = 10.0,
            preeditLength = 5,
            textLength = 2,
            coherence = 0.0,
            adaptiveBonus = 0.0,
            exactReading = false,
            singleSyllableInput = false,
        )
        assertEquals(10.0, matched, 1e-9)
        assertEquals(10.0 - CompositeCandidateScore.EXACT_READING_MISS_PENALTY, missed, 1e-9)
    }

    @Test
    fun moreCorpusFrequencyNeverScoresLower() {
        val frequency = mapOf("常见词" to 100_000.0, "冷门词" to 1.0)
        val ranker = DefaultCandidateRanker(
            frequencyOf = { word -> frequency[word] ?: 0.0 },
            alignment = { _, _ -> SyllableAligner.ALIGNED },
            clock = { 0L },
        )
        val common = ranker.score("changjianci", "常见词")
        val rare = ranker.score("changjianci", "冷门词")
        assertTrue("common=$common rare=$rare", common > rare)
    }

    @Test
    fun aMisalignedWordScoresBelowTheAlignedOne() {
        val ranker = DefaultCandidateRanker(
            frequencyOf = { 1.0 },
            alignment = { _, word ->
                if (word == "对齐") SyllableAligner.ALIGNED else SyllableAligner.MISALIGNED
            },
            clock = { 0L },
        )
        assertTrue(ranker.score("duiqi", "对齐") > ranker.score("duiqi", "错位"))
    }

    @Test
    fun phraseBonusIsAdditiveNotSubtractive() {
        val ranker = DefaultCandidateRanker(
            frequencyOf = { 0.0 },
            alignment = { _, _ -> SyllableAligner.ALIGNED },
            phraseWords = { word -> word == "短语" },
            clock = { 0L },
        )
        val phrase = ranker.score("duanyu", "短语")
        val other = ranker.score("duanyu", "断言")
        assertEquals(DefaultCandidateRanker.PHRASE_BONUS, phrase - other, 1e-9)
        assertTrue(phrase > other)
    }
}
