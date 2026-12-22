/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.candidates.CandidateRanker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `m05700` 26 键组合打分的符号门禁。
 *
 * 全链路约定是「分越高越靠前」（[CandidateLayers.merge] 用 `thenByDescending`，
 * [org.fcitx.fcitx5.android.data.ranking.DefaultCandidateRanker] 的罚分为负）。
 * 这组用例把 [CompositeCandidateScore] 的四项修正逐个钉死方向，防止再出现
 * “连贯的词被扣分 / 读音不匹配的词被加分 / 单字被压到词后面”。
 */
class CompositeCandidateScoreTest {
    @org.junit.Test fun observedWholeWordsOnlyBreakCloseTies() {
        val scores = object : org.fcitx.fcitx5.android.data.lm.LmScores {
            override fun unigram(word: String) = 0f
            override fun bigram(prev: String, word: String) = when (prev to word) {
                "制订" to "方案" -> -0.4f
                "制订" to "方岸" -> -4f
                else -> 0f
            }
        }
        fun bonus(w: String) = org.fcitx.fcitx5.android.data.lm.CharBigramScorer.contextBonus("制订", w, scores)
        check(bonus("方案") in 0.08..0.1)
        check(bonus("方岸") == 0.0 && bonus("未知") == 0.0)
    }


    private fun compose(
        base: Double = 0.0,
        preeditLength: Int = 2,
        textLength: Int = 1,
        coherence: Double = 0.0,
        adaptiveBonus: Double = 0.0,
        exactReading: Boolean? = null,
        singleSyllableInput: Boolean = false,
    ) = CompositeCandidateScore.compose(
        base = base,
        preeditLength = preeditLength,
        textLength = textLength,
        coherence = coherence,
        adaptiveBonus = adaptiveBonus,
        exactReading = exactReading,
        singleSyllableInput = singleSyllableInput,
    )

    @Test
    fun coherenceAddsInsteadOfSubtracting() {
        val incoherent = compose(preeditLength = 6, textLength = 2, coherence = 0.0)
        val coherent = compose(preeditLength = 6, textLength = 2, coherence = 1.0)
        assertTrue(
            "连贯度必须加分：coherent=$coherent 应高于 incoherent=$incoherent",
            coherent > incoherent,
        )
        assertEquals(
            CompositeCandidateScore.COHERENCE_WEIGHT,
            coherent - incoherent,
            1e-9,
        )
    }

    @Test
    fun coherenceIgnoredOnShortPreeditOrSingleCharacter() {
        val shortPreedit = compose(preeditLength = 3, textLength = 2, coherence = 1.0)
        assertEquals(0.0, shortPreedit, 1e-9)
        val singleChar = compose(preeditLength = 8, textLength = 1, coherence = 1.0)
        assertEquals(0.0, singleChar, 1e-9)
    }

    @Test
    fun adaptiveBonusAddsInsteadOfSubtracting() {
        val cold = compose(base = 0.2, preeditLength = 4, textLength = 2)
        val warm = compose(base = 0.2, preeditLength = 4, textLength = 2, adaptiveBonus = 0.35)
        assertTrue("缓存加成必须加分：warm=$warm 应高于 cold=$cold", warm > cold)
        assertEquals(0.35, warm - cold, 1e-9)
    }

    @Test
    fun mismatchedReadingSinksBelowExactReading() {
        val exact = compose(preeditLength = 2, textLength = 1, exactReading = true)
        val miss = compose(preeditLength = 2, textLength = 2, exactReading = false)
        assertTrue("读音不匹配必须罚分：exact=$exact 应高于 miss=$miss", exact > miss)
        assertEquals(
            CompositeCandidateScore.EXACT_READING_MISS_PENALTY,
            exact - miss,
            1e-9,
        )
    }

    @Test
    fun nullExactReadingDoesNotPenalise() {
        assertEquals(
            compose(preeditLength = 5, textLength = 2),
            compose(preeditLength = 5, textLength = 2, exactReading = null),
            1e-9,
        )
    }

    @Test
    fun singleSyllableInputPutsCharactersBeforeWords() {
        val char = compose(preeditLength = 2, textLength = 1, exactReading = true, singleSyllableInput = true)
        val word = compose(preeditLength = 2, textLength = 2, exactReading = false, singleSyllableInput = true)
        assertTrue("单键必须先把字顶上来：char=$char 应高于 word=$word", char > word)
        assertEquals(
            CompositeCandidateScore.SINGLE_SYLLABLE_CHAR_BONUS +
                CompositeCandidateScore.EXACT_READING_MISS_PENALTY +
                CompositeCandidateScore.SINGLE_SYLLABLE_WORD_PENALTY,
            char - word,
            1e-9,
        )
    }

    @Test
    fun singleCharWithWrongReadingGetsNoCharacterBonus() {
        // 读音不对的单字不许拿「单键先给字」的奖励：否则 +1.2 与读音罚分 -0.6 相抵成 +0.6，
        // 反过来压过读音正确的候选（review 抓到的回归）。
        val match = compose(
            base = 0.50, preeditLength = 2, textLength = 1, exactReading = true, singleSyllableInput = true,
        )
        val mismatch = compose(
            base = 0.50, preeditLength = 2, textLength = 1, exactReading = false, singleSyllableInput = true,
        )
        assertEquals(
            "读音对上的单字拿 +bonus 且不吃读音罚分",
            CompositeCandidateScore.SINGLE_SYLLABLE_CHAR_BONUS +
                CompositeCandidateScore.EXACT_READING_MISS_PENALTY,
            match - mismatch,
            1e-9,
        )
        val word = compose(
            base = 0.50, preeditLength = 2, textLength = 2, exactReading = true, singleSyllableInput = true,
        )
        assertTrue("读音对的单字必须压过任意多字词：$match vs $word", match > word)
    }

    @Test
    fun higherBaseAlwaysWins() {
        // 同一组本地修正下，基准分高的一定还是高：不能出现“符号翻转把排序反过来”。
        val lowBase = compose(base = 0.10, preeditLength = 6, textLength = 2, coherence = 0.8)
        val highBase = compose(base = 0.15, preeditLength = 6, textLength = 2, coherence = 0.8)
        assertTrue(highBase > lowBase)
    }

    @Test
    fun nonFiniteInputsNeverLeak() {
        val nan = compose(
            base = Double.NaN,
            coherence = Double.NaN,
            adaptiveBonus = Double.NaN,
            exactReading = false,
            singleSyllableInput = true,
        )
        assertTrue("NaN 必须被吞掉，实际=$nan", nan.isFinite())
        val infinite = compose(base = Double.POSITIVE_INFINITY, coherence = Double.POSITIVE_INFINITY)
        assertTrue("Infinity 必须被吞掉，实际=$infinite", infinite.isFinite())
        val coerced = compose(preeditLength = 6, textLength = 2, coherence = 5.0)
        assertEquals(
            CompositeCandidateScore.COHERENCE_WEIGHT,
            coerced,
            1e-9,
        )
    }

    /**
     * 端到端：[CandidateLayers.rank] + 本对象，`he` 必须先出单字，再出多字词。
     * 这是 26 键用户实际看到的顺序，也是“符号写反”最容易被发现的地方。
     */
    @Test
    fun rankerPutsExactCharactersBeforeLongerWordsForHe() {
        val exactReadings = setOf("和", "河", "喝")
        val ranker = CandidateRanker { _, text ->
            compose(
                base = 0.0,
                preeditLength = 2,
                textLength = text.length,
                exactReading = text in exactReadings,
                singleSyllableInput = true,
            )
        }
        val entries = listOf(
            Ranked("合肥", Layer.SENTENCE),
            Ranked("和", Layer.SENTENCE),
            Ranked("河北", Layer.SENTENCE),
            Ranked("河", Layer.SENTENCE),
            Ranked("喝", Layer.SENTENCE),
        )
        val ordered = CandidateLayers.rank(entries, "he", ranker).map { it.text }
        assertEquals(listOf("和", "河", "喝", "合肥", "河北").size, ordered.size)
        assertEquals(
            "单音节输入下单字必须整体排在多字词之前，实际=$ordered",
            setOf("和", "河", "喝"),
            ordered.take(3).toSet(),
        )
        assertTrue("合肥/河北 必须排在后面，实际=$ordered", ordered.drop(3).toSet() == setOf("合肥", "河北"))
    }

    /** 连贯度作用在组合层：同样基准分下，连贯的两字词必须排在不连贯的前面。 */
    @Test
    fun rankerPrefersCoherentWord() {
        val coherence = mapOf("我们" to 0.9, "莴门" to 0.0)
        val ranker = CandidateRanker { preedit, text ->
            compose(
                base = 0.0,
                preeditLength = preedit.length,
                textLength = text.length,
                coherence = coherence[text] ?: 0.0,
            )
        }
        val ordered = CandidateLayers.rank(
            listOf(Ranked("莴门", Layer.SENTENCE), Ranked("我们", Layer.SENTENCE)),
            "women",
            ranker,
        ).map { it.text }
        assertEquals("连贯度高的词必须在前，实际=$ordered", listOf("我们", "莴门"), ordered)
    }
}
