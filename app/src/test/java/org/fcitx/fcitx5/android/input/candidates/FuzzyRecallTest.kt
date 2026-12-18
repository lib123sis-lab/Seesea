/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.ranking.SyllableAligner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 学习式模糊音召回的内核（纯函数部分）。
 *
 * 旧实现把整串当**一个音节**处理：`nihai` 只生成 `lihai`，再用 `reading != variant` 校验读音，
 * 而资产里存的是 `li'hai`，两个字串永远不相等 → 整词模糊召回恒为空，只有单音节（`chi`）有效。
 * 本类钉住三点：
 *
 * - 多音节输入按音节拆分，每个音节各扩展一个变体（`nihai → 厉害`、`cengsi → 城市`）；
 * - 读音校验按「去掉分隔符后逐字母比较」，`li'hai` 与 `lihai` 视为同一读音；
 * - 只有学习权重达到阈值的模糊对才召回，未学出的模糊对保持静默。
 */
class FuzzyRecallTest {

    private val full: NineKeyFull by lazy {
        NineKeyFull.parse(asset(FULL).readLines().asSequence())
    }

    /** 学出全部模糊对：只关心「变体能否落到词上」，不关心偏好数值。 */
    private val learnedAll: (String, String) -> Double = { typed, reading ->
        if (typed != reading && SyllableAligner.pairsBetween(typed, reading)?.isNotEmpty() == true) 0.5 else 0.0
    }

    @Test
    fun multiSyllableVariantReachesTheWholeWord() {
        val words = FuzzyRecall.recall("nihai", full, 3, learnedAll)
        assertTrue("expected 厉害 in $words", "厉害" in words)
    }

    @Test
    fun initialAndFinalPairsBothExpand() {
        // ch/c 声母 + s/sh 声母：cengsi → chengshi，命中的应是「城市」。
        val words = FuzzyRecall.recall("cengsi", full, 3, learnedAll)
        assertTrue("expected 城市 in $words", "城市" in words)
    }

    @Test
    fun singleCharacterIsNotInventedFromTheFullTable() {
        // 单字在 t9-index 里，t9-full 只有词：单音节召回召回不到单字，这是数据边界不是缺陷。
        assertTrue(FuzzyRecall.recall("ci", full, 3, learnedAll).isEmpty())
    }

    @Test
    fun unlearnedPairsStaySilent() {
        val words = FuzzyRecall.recall("nihai", full, 3) { _, _ -> 0.0 }
        assertTrue("an unlearned pair must not recall anything, got $words", words.isEmpty())
    }

    @Test
    fun nonPinyinInputIsIgnored() {
        val words = FuzzyRecall.recall("hello", full, 3, learnedAll)
        assertTrue("english must not go through fuzzy recall, got $words", words.isEmpty())
    }

    @Test
    fun variantReadingsCrossProductOfLearnedSyllables() {
        // cengsi：ceng→cheng 与 si→shi 都学出来了，所以要能组合出 chengshi（城市）。
        val variants = FuzzyRecall.variantReadings("cengsi", learnedAll)
        assertTrue("expected chengshi in $variants", "chengshi" in variants)
        assertTrue("expected cengshi in $variants", "cengshi" in variants)
        assertTrue("the typed reading itself must not be a variant", "cengsi" !in variants)
    }

    @Test
    fun variantReadingsWithoutLearnedPairIsEmpty() {
        assertTrue(FuzzyRecall.variantReadings("nihai") { _, _ -> 0.0 }.isEmpty())
    }

    private fun asset(path: String): File =
        listOf(File("src/main/assets/$path"), File("app/src/main/assets/$path"))
            .firstOrNull { it.isFile }
            ?: throw AssertionError("missing asset $path under ${File(".").absolutePath}")

    private companion object {
        const val FULL = "usr/share/fcitx5/pinyin/t9-full.txt"
    }
}
