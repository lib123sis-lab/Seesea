/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G50：同音字上下文纠错是纯函数，所有边界都能在 JVM 上钉住，不必起模拟器。
 *
 * 读音表和 bigram 都注入假表：真表是打包资产，单测里不该依赖它是否存在。行为契约只有
 * 三条：**同音**、**有正证据**、**只换前两名**；任何一条不满足都必须返回空列表（= 不产生
 * chip），因为这条链路上唯一不可接受的结果是「静默改字」。
 *
 * 注入的 bigram 用「关联强度」口径（生产实现是 log10 PMI）：正数 = 比随机搭配更常见，
 * 0 = 未见过这一对，NaN = 表坏了。
 */
class ContextCorrectionTest {

    /** 假读音表：只覆盖测试用到的字；查不到视为「没有读音」。 */
    private val readings = mapOf(
        "是" to "shi",
        "事" to "shi",
        "市" to "shi",
        "试" to "shi",
        "四" to "si",
        "这" to "zhe",
        "件" to "jian",
        "好" to "hao",
    )

    private val pinyinOf: (String) -> String? = { readings[it] }

    /** 固定「上一个词」为「这」，只按候选给分；没列出的词按「没见过」返回 0。 */
    private fun bigramFor(previous: String, vararg scores: Pair<String, Double>): (String, String) -> Double {
        val table = scores.toMap()
        return { prev, word ->
            if (prev == previous) table[word] ?: 0.0 else 0.0
        }
    }

    @Test
    fun homophoneTopTwoAndBigramPrefersSecondSwaps() {
        // 「这」+「事」的搭配强度明显高于「这」+「是」，但引擎按词频把「是」排前。
        val bigram = bigramFor("这", "是" to 0.04, "事" to 0.30)
        val result = ContextCorrection.correct("shi", listOf("是", "事"), listOf("这"), bigram, pinyinOf)
        assertEquals(listOf("事", "是"), result)
    }

    @Test
    fun bigramPrefersFirstKeepsEngineOrder() {
        val bigram = bigramFor("这", "是" to 0.30, "事" to 0.04)
        val result = ContextCorrection.correct("shi", listOf("是", "事"), listOf("这"), bigram, pinyinOf)
        assertTrue(result.isEmpty())
    }

    @Test
    fun differentReadingsNeverCorrect() {
        // 不同音说明引擎选的可能根本不是同音字，不属于这一类问题——即使第二名分数更高。
        val bigram = bigramFor("这", "是" to 0.01, "四" to 0.50)
        val result = ContextCorrection.correct("shi", listOf("是", "四"), listOf("这"), bigram, pinyinOf)
        assertTrue(result.isEmpty())
    }

    @Test
    fun singleCandidateNeverCorrects() {
        val bigram = bigramFor("这", "事" to 0.50)
        assertTrue(ContextCorrection.correct("shi", listOf("事"), listOf("这"), bigram, pinyinOf).isEmpty())
        assertTrue(ContextCorrection.correct("shi", emptyList(), listOf("这"), bigram, pinyinOf).isEmpty())
    }

    @Test
    fun emptyContextNeverCorrects() {
        val bigram = bigramFor("这", "是" to 0.01, "事" to 0.90)
        assertTrue(ContextCorrection.correct("shi", listOf("是", "事"), emptyList(), bigram, pinyinOf).isEmpty())
        // 只有空白项的上下文同样等于「用户没上屏上下文」。
        assertTrue(
            ContextCorrection.correct("shi", listOf("是", "事"), listOf("", "   "), bigram, pinyinOf).isEmpty()
        )
    }

    @Test
    fun emptyPreeditNeverCorrects() {
        val bigram = bigramFor("这", "是" to 0.01, "事" to 0.90)
        assertTrue(ContextCorrection.correct("", listOf("是", "事"), listOf("这"), bigram, pinyinOf).isEmpty())
        assertTrue(ContextCorrection.correct("  ", listOf("是", "事"), listOf("这"), bigram, pinyinOf).isEmpty())
    }

    @Test
    fun nanEvidenceNeverCorrects() {
        assertTrue(
            ContextCorrection.correct("shi", listOf("是", "事"), listOf("这"), { _, _ ->
                Double.NaN
            }, pinyinOf).isEmpty()
        )
    }

    @Test
    fun nonPositiveEvidenceNeverCorrects() {
        // 0 是「没见过这一对」的退避值，不是概率；拿它当分数会让随机搭配胜出。
        assertTrue(
            ContextCorrection.correct("shi", listOf("是", "事"), listOf("这"), { _, _ -> 0.0 }, pinyinOf).isEmpty()
        )
        assertTrue(
            ContextCorrection.correct("shi", listOf("是", "事"), listOf("这"), { _, _ -> -0.2 }, pinyinOf).isEmpty()
        )
        // 第一名没有证据、第二名有：仍然不纠正（守的是「必须有正证据」这一条）。
        val halfKnown = bigramFor("这", "事" to 0.10)
        assertTrue(
            ContextCorrection.correct("shi", listOf("是", "事"), listOf("这"), halfKnown, pinyinOf).isEmpty()
        )
    }

    @Test
    fun tieKeepsEngineOrder() {
        // 完全并列时靠 0.02 的名次先验保持原序，不换位。
        assertTrue(
            ContextCorrection.correct("shi", listOf("是", "事"), listOf("这"), { _, _ -> 0.5 }, pinyinOf).isEmpty()
        )
    }

    @Test
    fun swapKeepsLengthAndHasNoDuplicates() {
        val bigram = bigramFor("这", "是" to 0.04, "事" to 0.30)
        val result = ContextCorrection.correct("shi", listOf("是", "事"), listOf("这"), bigram, pinyinOf)
        assertEquals(2, result.size)
        assertEquals(result.size, result.distinct().size)
        assertEquals(setOf("是", "事"), result.toSet())
    }

    @Test
    fun onlyTopTwoCanSwap() {
        // 第三名的分数再高也不产生 chip：只对「当前第 2 名」给出纠正。
        val bigram = bigramFor("这", "是" to 0.01, "事" to 0.02, "市" to 0.90)
        val result = ContextCorrection.correct("shi", listOf("是", "事", "市"), listOf("这"), bigram, pinyinOf)
        assertTrue(result.isEmpty())
    }

    @Test
    fun unseenLaterCandidatesDoNotSuppressSupportedTopTwo() {
        val bigram = bigramFor("这", "是" to 0.04, "事" to 0.30)
        val result = ContextCorrection.correct("shi", listOf("是", "事", "市", "试"), listOf("这"), bigram, pinyinOf)
        assertEquals(listOf("事", "是"), result)
        val weakerLater = bigramFor("这", "是" to 0.04, "事" to 0.30, "市" to -0.5)
        assertEquals(listOf("事", "是"),
            ContextCorrection.correct("shi", listOf("是", "事", "市"), listOf("这"), weakerLater, pinyinOf))
    }

    @Test
    fun supportedLaterWinnerStillSuppressesWhenAnotherLaterCandidateIsUnseen() {
        val bigram = bigramFor("这", "是" to 0.04, "事" to 0.30, "试" to 0.90)
        val result = ContextCorrection.correct("shi", listOf("是", "事", "市", "试"), listOf("这"), bigram, pinyinOf)
        assertTrue(result.isEmpty())
    }

    @Test
    fun missingSecondEvidenceAndInvalidLaterScoreStillReject() {
        val missingSecond = bigramFor("这", "是" to 0.04)
        assertTrue(ContextCorrection.correct("shi", listOf("是", "事", "市"), listOf("这"), missingSecond, pinyinOf).isEmpty())
        val invalidLater: (String, String) -> Double = { _, word ->
            when (word) { "是" -> 0.04; "事" -> 0.30; else -> Double.NaN }
        }
        assertTrue(ContextCorrection.correct("shi", listOf("是", "事", "市"), listOf("这"), invalidLater, pinyinOf).isEmpty())
    }

    @Test
    fun blankContextEntriesAreSkipped() {
        val bigram = bigramFor("这", "是" to 0.04, "事" to 0.30)
        val result = ContextCorrection.correct("shi", listOf("是", "事"), listOf("", "这", "  "), bigram, pinyinOf)
        assertEquals(listOf("事", "是"), result)
    }

    @Test
    fun chipTextRoundTripsToTheWordToCommit() {
        assertEquals("\u2192事", ContextCorrection.chipText("事"))
        assertEquals("事", ContextCorrection.wordOfChip("→事"))
        // 普通 chip 不是纠错 chip：没有箭头就返回 null，commitAuxiliary 才会原样上屏。
        assertNull(ContextCorrection.wordOfChip("事"))
        assertNull(ContextCorrection.wordOfChip("→"))
        assertNotNull(ContextCorrection.wordOfChip("→好"))
    }
}
