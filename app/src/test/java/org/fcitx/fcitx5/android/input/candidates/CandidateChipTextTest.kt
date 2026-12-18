/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * m04100: a candidate whose text carries no visible code point used to render as an empty chip at
 * the head of the strip (26 键打 n 时首候选几乎空白), pushing the real candidate to slot 2.
 */
class CandidateChipTextTest {

    @Test
    fun ordinaryTextIsRenderable() {
        assertTrue(CandidateChipText.isRenderable("年"))
        assertTrue(CandidateChipText.isRenderable("zhu"))
        assertTrue(CandidateChipText.isRenderable("😊"))
        assertTrue(CandidateChipText.isRenderable("🏳️‍🌈"))
        assertTrue(CandidateChipText.isRenderable("-"))
    }

    @Test
    fun emptyAndInvisibleTextIsNotRenderable() {
        assertFalse(CandidateChipText.isRenderable(""))
        assertFalse(CandidateChipText.isRenderable(" "))
        assertFalse(CandidateChipText.isRenderable("\u00A0"))
        assertFalse(CandidateChipText.isRenderable("\u200B"))
        assertFalse(CandidateChipText.isRenderable("\u200D"))
        assertFalse(CandidateChipText.isRenderable("\u2060"))
        assertFalse(CandidateChipText.isRenderable("\uFEFF"))
        assertFalse(CandidateChipText.isRenderable("\u0301"))
        assertFalse(CandidateChipText.isRenderable(" \u200B\u0301 "))
    }

    @Test
    fun invisibleCandidatesAreDroppedAndIndicesStayAligned() {
        val texts = arrayOf("", "zhǔ", " ", "年", "\u200B", "尼", "南")
        val indices = intArrayOf(0, 1, 2, 3, 4, 5, 6)

        val (keptTexts, keptIndices) = CandidateChipText.dropInvisible(texts, indices)

        assertArrayEquals(arrayOf("zhǔ", "年", "尼", "南"), keptTexts)
        // 点击第 i 枚必须仍然提交它自己的候选：索引随文本一起裁剪。
        assertArrayEquals(intArrayOf(1, 3, 5, 6), keptIndices)
    }

    @Test
    fun visibleStripIsReturnedAsIs() {
        val texts = arrayOf("年", "尼", "南")
        val indices = intArrayOf(3, 5, 6)

        val (keptTexts, keptIndices) = CandidateChipText.dropInvisible(texts, indices)

        assertSame(texts, keptTexts)
        assertSame(indices, keptIndices)
    }

    @Test
    fun misalignedArraysAreLeftToTheCaller() {
        val texts = arrayOf("", "年")
        val indices = intArrayOf(0)

        val (keptTexts, keptIndices) = CandidateChipText.dropInvisible(texts, indices)

        assertSame(texts, keptTexts)
        assertSame(indices, keptIndices)
    }

    @Test
    fun stripLosingEveryChipBecomesEmptyInsteadOfBlankPills() {
        val (keptTexts, keptIndices) =
            CandidateChipText.dropInvisible(arrayOf("", "  ", "\u200B"), intArrayOf(0, 1, 2))

        assertTrue(keptTexts.isEmpty())
        assertTrue(keptIndices.isEmpty())
    }
}
