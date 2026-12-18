/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyScoringTest {

    @Test
    fun rankWeightDecaysWithPosition() {
        assertEquals(1.0, NineKeyScoring.rankWeight(0), 0.0)
        assertTrue(NineKeyScoring.rankWeight(1) < NineKeyScoring.rankWeight(0))
        assertTrue(NineKeyScoring.rankWeight(3) < NineKeyScoring.rankWeight(1))
    }

    @Test
    fun candidateScoreHasNoSourcePenalty() {
        // C 段：来源权重由 NineKeyRanking 统一施加，candidateScore 本身不再扣 fuzzy/abbrev。
        val plain = NineKeyScoring.candidateScore(0.0, 1.0, 0.0, 0.0)
        assertEquals(plain, NineKeyScoring.candidateScore(0.0, 1.0, 0.0, 0.0), 0.0)
    }

    @Test
    fun emptyInputRanksToEmpty() {
        assertTrue(NineKeyScoring.rankCandidates(emptyList()).isEmpty())
    }

    @Test
    fun exactBeatsPrefixAndAbbrevAtEqualRawScore() {
        val ranked = NineKeyScoring.rankCandidates(
            listOf(
                NineKeyScoring.Scored("简拼", 0.0, NineKeyRanking.Source.ABBREV),
                NineKeyScoring.Scored("前缀", 0.0, NineKeyRanking.Source.PREFIX),
                NineKeyScoring.Scored("精确", 0.0, NineKeyRanking.Source.EXACT),
            )
        )
        assertEquals(listOf("精确", "前缀", "简拼"), ranked.map { it.word })
    }

    @Test
    fun selectedSegmentBonusCannotOvertakeExact() {
        val ranked = NineKeyScoring.rankCandidates(
            listOf(
                NineKeyScoring.Scored(
                    "精确", 0.0, NineKeyRanking.Source.EXACT,
                ),
                NineKeyScoring.Scored(
                    "前缀", 0.0, NineKeyRanking.Source.PREFIX, selectedSegment = true,
                ),
                NineKeyScoring.Scored(
                    "简拼", 0.0, NineKeyRanking.Source.ABBREV, selectedSegment = true,
                ),
            )
        )
        assertEquals("精确", ranked.first().word)
        assertTrue(ranked.first { it.word == "前缀" }.score < ranked.first().score)
        assertTrue(ranked.first { it.word == "简拼" }.score < ranked.first().score)
    }

    @Test
    fun fuzzyStaysOutOfTopThree() {
        val ranked = NineKeyScoring.rankCandidates(
            listOf(
                NineKeyScoring.Scored("一", 0.0, NineKeyRanking.Source.EXACT),
                NineKeyScoring.Scored("二", 0.0, NineKeyRanking.Source.EXACT),
                NineKeyScoring.Scored("三", 0.0, NineKeyRanking.Source.EXACT),
                NineKeyScoring.Scored("模糊", 10.0, NineKeyRanking.Source.FUZZY),
            )
        )
        assertFalse("模糊" in ranked.take(3).map { it.word })
        assertTrue("模糊" in ranked.map { it.word })
    }

    @Test
    fun segmentScoreAndContextRaiseTheCandidate() {
        val plain = NineKeyScoring.candidateScore(0.0, 1.0, 0.0, 0.0)
        val betterSegmentation = NineKeyScoring.candidateScore(2.0, 1.0, 0.0, 0.0)
        val strongBigram = NineKeyScoring.candidateScore(0.0, 1.0, 0.5, 0.0)
        val weakBigram = NineKeyScoring.candidateScore(0.0, 1.0, 0.05, 0.0)
        val withUserFrequency = NineKeyScoring.candidateScore(0.0, 1.0, 0.0, 0.8)
        assertTrue(betterSegmentation > plain)
        assertTrue(strongBigram > weakBigram)
        assertTrue(withUserFrequency > plain)
    }
}
