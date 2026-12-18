/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking.Source
import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C 排序与权重（清单 76–110）纯函数层单测。
 *
 * 覆盖：四档权重、选中切分加分与封顶、来源判定优先级、稳定排序同分规则、
 * 去重取最高分、分层配额 composeByTier、边界与可复现性。
 */
class NineKeyRankingTest {

    private val eps = 1e-9

    private fun ranked(word: String, score: Double, code: String = "64", source: Source = Source.EXACT) =
        NineKeyRanking.Ranked(word = word, code = code, score = score, source = source)

    private fun rankedSeries(scores: List<Double>, length: Int, source: Source = Source.EXACT): List<NineKeyRanking.Ranked> =
        scores.mapIndexed { index, score -> ranked(word(length, index), score, source = source) }

    /** 生成互不相同、长度精确为 [length] 的 CJK 词，避免去重干扰计数断言。 */
    private fun word(length: Int, index: Int): String {
        val chars = CharArray(length)
        for (i in 0 until length) {
            chars[i] = (0x4E00 + (index * 17 + i * 43) % 0x5000).toChar()
        }
        return String(chars)
    }

    // ---------------------------------------------------------------------------------------
    // 四档权重
    // ---------------------------------------------------------------------------------------

    @Test
    fun exactDoublesBaseScore() {
        assertEquals(2.0, NineKeyRanking.score(1.0, Source.EXACT), eps)
        assertEquals(1.0, NineKeyRanking.score(0.5, Source.EXACT), eps)
    }

    @Test
    fun prefixDecaysNinetyPercentPerExtraDigit() {
        assertEquals(0.9, NineKeyRanking.score(1.0, Source.PREFIX, extraDigits = 1), eps)
        assertEquals(0.81, NineKeyRanking.score(1.0, Source.PREFIX, extraDigits = 2), eps)
        assertEquals(0.729, NineKeyRanking.score(1.0, Source.PREFIX, extraDigits = 3), eps)
    }

    @Test
    fun prefixWithZeroExtraDigitsKeepsBase() {
        assertEquals(1.0, NineKeyRanking.score(1.0, Source.PREFIX, extraDigits = 0), eps)
        assertEquals(1.0, NineKeyRanking.multiplier(Source.PREFIX, 0), eps)
    }

    @Test
    fun abbreviationMultiplierStaysBelowFullPinyin() {
        assertEquals(0.85, NineKeyRanking.score(1.0, Source.ABBREV), eps)
        assertTrue(NineKeyRanking.multiplier(Source.ABBREV) < NineKeyRanking.multiplier(Source.EXACT))
    }

    @Test
    fun fuzzyPenaltyIsFixedMinusZeroPointThreeFive() {
        assertEquals(0.65, NineKeyRanking.score(1.0, Source.FUZZY), eps)
        assertEquals(-0.35, NineKeyRanking.score(0.0, Source.FUZZY), eps)
    }

    @Test
    fun negativeBaseIsClampedToZeroForMultipliers() {
        assertEquals(0.0, NineKeyRanking.score(-2.0, Source.EXACT), eps)
        assertEquals(0.0, NineKeyRanking.score(-2.0, Source.PREFIX, extraDigits = 2), eps)
        assertEquals(-0.35, NineKeyRanking.score(-2.0, Source.FUZZY), eps)
    }

    // ---------------------------------------------------------------------------------------
    // 选段加分与封顶
    // ---------------------------------------------------------------------------------------

    @Test
    fun selectedSegmentAddsOneToEveryTier() {
        assertEquals(2.0 + 1.0, NineKeyRanking.score(1.0, Source.EXACT, selectedSegment = true), eps)
        assertEquals(1.0 + 1.0, NineKeyRanking.score(1.0, Source.PREFIX, extraDigits = 0, selectedSegment = true), eps)
        assertEquals(0.85 + 1.0, NineKeyRanking.score(1.0, Source.ABBREV, selectedSegment = true), eps)
        assertEquals(0.65 + 1.0, NineKeyRanking.score(1.0, Source.FUZZY, selectedSegment = true), eps)
    }

    @Test
    fun selectedSegmentBonusIsCappedWithExactMultiplier() {
        // 1.0 → exact 2.0，选段再加 1.0 得 3.0（加成 2.0，未超上限）。
        val selectedAtOne = NineKeyRanking.score(1.0, Source.EXACT, selectedSegment = true)
        assertEquals(3.0, selectedAtOne, eps)

        // base 2.0 → exact 4.0，选段加成 (2.0+1.0) 被封顶到 2.0，因此仍为 4.0。
        val selectedAtTwo = NineKeyRanking.score(2.0, Source.EXACT, selectedSegment = true)
        assertEquals(4.0, selectedAtTwo, eps)
        assertEquals(4.0, NineKeyRanking.score(2.0, Source.EXACT), eps)

        // 高 base 时加成封顶，不会出现 6.0 这种爆分。
        assertTrue(selectedAtTwo < 6.0)
    }

    @Test
    fun earlierTierAlwaysWinsAtSameBase() {
        val exact = NineKeyRanking.score(1.0, Source.EXACT)
        val prefix = NineKeyRanking.score(1.0, Source.PREFIX, extraDigits = 1)
        val abbrev = NineKeyRanking.score(1.0, Source.ABBREV)
        val fuzzy = NineKeyRanking.score(1.0, Source.FUZZY)
        assertTrue(exact > prefix && prefix > abbrev && abbrev > fuzzy)
    }

    // ---------------------------------------------------------------------------------------
    // 来源判定
    // ---------------------------------------------------------------------------------------

    @Test
    fun sourceOfPrefersExactThenPrefixThenAbbrevThenFuzzy() {
        assertEquals(Source.EXACT, NineKeyRanking.sourceOf("97767", "97767", "97"))
        assertEquals(Source.PREFIX, NineKeyRanking.sourceOf("97767", "977", "97"))
        // 完整拼音不以输入开头，但首字母序列相等 → 简拼。
        assertEquals(Source.ABBREV, NineKeyRanking.sourceOf("28926", "29", "29"))
        // 三者都不命中时，模糊变体最后兜底。
        assertEquals(Source.FUZZY, NineKeyRanking.sourceOf("64", "65", "64", fuzzyMatch = true))
        assertNull(NineKeyRanking.sourceOf("64", "12", "34"))
    }

    @Test
    fun abbreviationRequiresExactInitialsSequence() {
        assertTrue(NineKeyRanking.isAbbrev("29", "29"))
        // 前缀不算简拼命中（清单 79：只对首字母序列命中）。
        assertFalse(NineKeyRanking.isAbbrev("29", "2"))
        assertFalse(NineKeyRanking.isAbbrev("2", "29"))
    }

    @Test
    fun prefixExtraDigitsCountedOnlyForLongerCodes() {
        assertEquals(2, NineKeyRanking.extraDigits("6464", "64"))
        assertEquals(0, NineKeyRanking.extraDigits("64", "64"))
        assertEquals(0, NineKeyRanking.extraDigits("6", "64"))
    }

    @Test
    fun candidateFactoryClassifiesAndFillsExtraDigits() {
        val prefix = NineKeyRanking.candidate(
            word = "a", code = "6464", digits = "64", initials = "66", baseScore = 1.0,
        )
        assertEquals(Source.PREFIX, prefix?.source)
        assertEquals(2, prefix?.extraDigits)
        assertEquals(0.81, NineKeyRanking.score(prefix!!), eps)

        val abbrev = NineKeyRanking.candidate(
            word = "b", code = "28926", digits = "29", initials = "29", baseScore = 1.0,
        )
        assertEquals(Source.ABBREV, abbrev?.source)
        assertEquals(0.85, NineKeyRanking.score(abbrev!!), eps)
    }

    @Test
    fun candidateFactoryReturnsNullWhenNothingMatches() {
        assertNull(
            NineKeyRanking.candidate(
                word = "a", code = "34", digits = "12", initials = "56", baseScore = 1.0,
            )
        )
    }

    @Test
    fun candidateFactoryMarksSelectedSegment() {
        val candidate = NineKeyRanking.candidate(
            word = "a", code = "64", digits = "64", initials = "64",
            baseScore = 0.5, selectedSegment = true,
        )
        // 0.5 × 2.0 = 1.0，选段 +1.0 → 2.0。
        assertEquals(2.0, NineKeyRanking.score(candidate!!), eps)
    }

    // ---------------------------------------------------------------------------------------
    // 稳定排序
    // ---------------------------------------------------------------------------------------

    @Test
    fun rankOrdersFourTiersByScore() {
        val ranked = NineKeyRanking.rank(
            listOf(
                NineKeyRanking.Candidate("d", "64", 1.0, Source.FUZZY),
                NineKeyRanking.Candidate("c", "64", 1.0, Source.ABBREV),
                NineKeyRanking.Candidate("b", "6464", 1.0, Source.PREFIX, extraDigits = 1),
                NineKeyRanking.Candidate("a", "64", 0.5, Source.EXACT),
            )
        )
        assertEquals(listOf("a", "b", "c", "d"), ranked.map { it.word })
    }

    @Test
    fun rankKeepsHighestScoreForRepeatedWord() {
        val ranked = NineKeyRanking.rank(
            listOf(
                NineKeyRanking.Candidate("你", "64", 0.4, Source.EXACT),
                NineKeyRanking.Candidate("你", "64", 1.0, Source.ABBREV),
            )
        )
        assertEquals(1, ranked.size)
        assertEquals(0.85, ranked.single().score, eps)
        assertEquals(Source.ABBREV, ranked.single().source)
    }

    @Test
    fun rankTieBreaksByShorterCodeFirst() {
        val ranked = NineKeyRanking.rank(
            listOf(
                NineKeyRanking.Candidate("a", "6464", 0.5, Source.EXACT),
                NineKeyRanking.Candidate("b", "64", 0.5, Source.EXACT),
            )
        )
        assertEquals(listOf("b", "a"), ranked.map { it.word })
    }

    @Test
    fun rankTieBreaksByCodeLexicographicOrder() {
        val ranked = NineKeyRanking.rank(
            listOf(
                NineKeyRanking.Candidate("b", "65", 0.5, Source.EXACT),
                NineKeyRanking.Candidate("a", "64", 0.5, Source.EXACT),
            )
        )
        assertEquals(listOf("a", "b"), ranked.map { it.word })
    }

    @Test
    fun fuzzyNeverEntersTheTopThree() {
        // 模糊候选即使 base 极高，也只能排到第 4 位（清单 80）。
        val result = NineKeyRanking.rank(
            listOf(
                NineKeyRanking.Candidate("模", "64", 100.0, Source.FUZZY),
                NineKeyRanking.Candidate("精", "64", 1.0, Source.EXACT),
                NineKeyRanking.Candidate("前", "64", 0.5, Source.EXACT),
                NineKeyRanking.Candidate("简", "64", 0.4, Source.ABBREV),
            ),
        )
        assertTrue(result.take(3).none { it.source == Source.FUZZY })
        assertEquals("模", result[3].word)
    }

    @Test
    fun fuzzyCanStayInTopThreeWhenFewerThanThreeNonFuzzy() {
        val result = NineKeyRanking.rank(
            listOf(
                NineKeyRanking.Candidate("模", "64", 1.0, Source.FUZZY),
                NineKeyRanking.Candidate("精", "64", 0.1, Source.EXACT),
            ),
        )
        assertEquals(listOf("精", "模"), result.map { it.word })
    }

    @Test
    fun rankTieBreaksByWordWhenCodeIsEqual() {
        val ranked = NineKeyRanking.rank(
            listOf(
                NineKeyRanking.Candidate("b", "64", 0.5, Source.EXACT),
                NineKeyRanking.Candidate("a", "64", 0.5, Source.EXACT),
            )
        )
        assertEquals(listOf("a", "b"), ranked.map { it.word })
    }

    @Test
    fun rankIsReproducibleAcrossInputOrder() {
        val candidates = listOf(
            NineKeyRanking.Candidate("甲", "64", 1.0, Source.EXACT),
            NineKeyRanking.Candidate("乙", "6464", 1.0, Source.PREFIX, extraDigits = 1),
            NineKeyRanking.Candidate("丙", "64", 0.5, Source.ABBREV),
            NineKeyRanking.Candidate("丁", "64", 0.5, Source.FUZZY),
        )
        val forward = NineKeyRanking.rank(candidates)
        val backward = NineKeyRanking.rank(candidates.reversed())
        assertEquals(forward, backward)
    }

    @Test
    fun rankSkipsBlankWords() {
        val ranked = NineKeyRanking.rank(
            listOf(
                NineKeyRanking.Candidate(" ", "64", 9.0, Source.EXACT),
                NineKeyRanking.Candidate("a", "64", 1.0, Source.EXACT),
            )
        )
        assertEquals(listOf("a"), ranked.map { it.word })
    }

    @Test
    fun rankEmptyInputIsEmpty() {
        assertTrue(NineKeyRanking.rank(emptyList()).isEmpty())
    }

    @Test
    fun versionIsDeclared() {
        assertEquals(2, NineKeyRanking.VERSION)
    }

    // ---------------------------------------------------------------------------------------
    // 分层配额 composeByTier
    // ---------------------------------------------------------------------------------------

    @Test
    fun tierQuotasMatchSpec() {
        assertEquals(8, NineKeyResultLimits.TierQuotas.SINGLE)
        assertEquals(10, NineKeyResultLimits.TierQuotas.DOUBLE)
        assertEquals(6, NineKeyResultLimits.TierQuotas.SHORTHAND)
        assertEquals(24, NineKeyResultLimits.TierQuotas.TOTAL_MIN)
        assertEquals(30, NineKeyResultLimits.TierQuotas.TOTAL_MAX)
    }

    @Test
    fun composeByTierReservesEightSingles() {
        // 30 个双字词占满前 30 名，8 个单字排在末尾；配额仍要把 8 个单字拉进来。
        val doubles = rankedSeries((100 downTo 71).map { it.toDouble() }, length = 2)
        val singles = rankedSeries((10 downTo 3).map { it.toDouble() }, length = 1)
        val result = NineKeyResultLimits.composeByTier(doubles + singles)
        assertEquals(30, result.size)
        assertEquals(8, result.count { it.word.length == 1 })
    }

    @Test
    fun composeByTierReservesTenDoubles() {
        // 30 个单字词占满前排，10 个双字词在末尾；双字配额必须保留 10 个。
        val singles = rankedSeries((100 downTo 71).map { it.toDouble() }, length = 1)
        val doubles = rankedSeries((10 downTo 1).map { it.toDouble() }, length = 2)
        val result = NineKeyResultLimits.composeByTier(singles + doubles)
        assertEquals(30, result.size)
        assertEquals(10, result.count { it.word.length == 2 })
    }

    @Test
    fun composeByTierReservesShorthandCandidates() {
        val singles = rankedSeries((100 downTo 71).map { it.toDouble() }, length = 1)
        val shorthand = (1..8).map { ranked("战双帕弥" + it, 1.0, source = Source.ABBREV) }
        val result = NineKeyResultLimits.composeByTier(singles + shorthand)
        assertEquals(30, result.size)
        assertEquals(6, result.count { it.source == Source.ABBREV })
    }

    @Test
    fun composeByTierCapsAtThirtyAndKeepsRankedOrder() {
        val input = rankedSeries((100 downTo 61).map { it.toDouble() }, length = 2)
        val result = NineKeyResultLimits.composeByTier(input)
        assertEquals(30, result.size)
        assertEquals(input.first().word, result.first().word)
        val positions = result.map { input.indexOf(it) }
        assertEquals(positions.sorted(), positions)
    }

    @Test
    fun composeByTierReturnsEverythingWhenBelowMinimum() {
        val input = rankedSeries((10 downTo 1).map { it.toDouble() }, length = 2)
        val result = NineKeyResultLimits.composeByTier(input)
        assertEquals(10, result.size)
    }

    @Test
    fun composeByTierDeduplicatesWordsKeepingFirstPosition() {
        val input = listOf(
            ranked("甲乙", 9.0, code = "64"),
            ranked("甲乙", 100.0, code = "64"),
            ranked("丙丁", 8.0, code = "64"),
        )
        val result = NineKeyResultLimits.composeByTier(input)
        assertEquals(listOf("甲乙", "丙丁"), result.map { it.word })
        assertEquals(9.0, result.first().score, eps)
    }

    @Test
    fun composeByTierWordsWrapsTheSameOrder() {
        val input = rankedSeries((10 downTo 1).map { it.toDouble() }, length = 2)
        assertEquals(
            NineKeyResultLimits.composeByTier(input).map { it.word },
            NineKeyResultLimits.composeByTierWords(input),
        )
    }

    @Test
    fun composeByTierHonoursCustomQuotas() {
        val singles = rankedSeries((10 downTo 1).map { it.toDouble() }, length = 1)
        val result = NineKeyResultLimits.composeByTier(
            singles,
            singleQuota = 2,
            doubleQuota = 0,
            shorthandQuota = 0,
            totalMin = 4,
            totalMax = 4,
        )
        assertEquals(4, result.size)
        assertEquals(2, result.take(2).count { it.word.length == 1 })
    }

    @Test
    fun tierOfClassifiesByLength() {
        assertEquals(NineKeyResultLimits.Tier.SINGLE, NineKeyResultLimits.tierOf("我"))
        assertEquals(NineKeyResultLimits.Tier.DOUBLE, NineKeyResultLimits.tierOf("你好"))
        assertEquals(NineKeyResultLimits.Tier.TRIPLE, NineKeyResultLimits.tierOf("不可以"))
        assertEquals(NineKeyResultLimits.Tier.OTHER, NineKeyResultLimits.tierOf("战双帕弥什"))
    }

    @Test
    fun everydayFuzzyCandidateCannotPassExactEvenWithHigherBase() {
        val exact = NineKeyRanking.Candidate("还吧", "42628", baseScore = 0.1, source = Source.EXACT)
        val fuzzy = NineKeyRanking.Candidate("好吧", "42628", baseScore = 99.0, source = Source.FUZZY)
        val result = NineKeyRanking.rank(listOf(fuzzy, exact))
        assertEquals(Source.EXACT, result.first().source)
    }

    // ---------------------------------------------------------------------------------------
    // 常用短语（ranking/common-phrases.tsv）提升：九键 xihuan 的 喜欢 排第 4 的真机反馈
    // ---------------------------------------------------------------------------------------

    @Test
    fun commonPhraseBoostLiftsTheExactCandidate() {
        val rare = NineKeyRanking.Candidate("异环", "944826", baseScore = 1.0, source = Source.EXACT)
        val phrase = NineKeyRanking.Candidate("喜欢", "944826", baseScore = 1.0, source = Source.EXACT)
        val lifted = NineKeyRanking.rank(listOf(rare, phrase)) { it == "喜欢" }
        assertEquals("喜欢", lifted.first().word)
        val plain = NineKeyRanking.rank(listOf(rare, phrase)) { false }
        // 无短语加成时两者同分；并列顺序由词面次序决定，这里只断言分数相等。
        assertEquals(2, plain.size)
        assertEquals(plain[0].score, plain[1].score, 1e-9)
    }

    @Test
    fun phraseBoostNeverLiftsAnAbbreviationOverAnExactHit() {
        val exact = NineKeyRanking.Candidate("喜欢", "944826", baseScore = 0.5, source = Source.EXACT)
        val abbrev = NineKeyRanking.Candidate("行吧", "42622", baseScore = 1.0, source = Source.ABBREV)
        val result = NineKeyRanking.rank(listOf(abbrev, exact)) { it == "行吧" }
        assertEquals(Source.EXACT, result.first().source)
    }

    @Test
    fun phraseBoostOnlyAppliesToExactCandidates() {
        assertEquals(
            NineKeyRanking.score(1.0, Source.ABBREV),
            NineKeyRanking.score(1.0, Source.ABBREV, phrase = true),
            eps,
        )
        assertEquals(
            3.0,
            NineKeyRanking.score(1.0, Source.EXACT, phrase = true),
            eps,
        )
    }
}
