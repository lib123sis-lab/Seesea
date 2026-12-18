/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * v0.5.8 用户反馈：候选条按候选字数至少显示 单字 5 / 二字 4 / 三字四字 3 / 五字以上 2 个。
 *
 * 这些用例把「字数 -> 一页下限」和「可用宽度 -> 单个 chip 上限宽度」两段纯算术钉死，
 * 组件与 adapter 只负责把结果套到 View 上。
 */
class CandidateChipBudgetTest {
    @org.junit.Test fun previewAndKeyboardUseMeasuredContentWidth() {
        fun slots(width: Int, compact: Boolean, count: Int = 16) =
            CandidateChipBudget.visibleCount(width, 1f, compact, "不", count)
        org.junit.Assert.assertEquals(5, slots(320, false))
        org.junit.Assert.assertEquals(6, slots(320, true))
        org.junit.Assert.assertEquals(8, slots(528, false))
        org.junit.Assert.assertEquals(10, slots(528, true))
        org.junit.Assert.assertEquals(2, slots(320, true, 2))
    }


    @Test
    fun singleCharKeepsFiveSlots() {
        assertEquals(5, CandidateChipBudget.minChipCount(1))
        assertEquals(5, CandidateChipBudget.minChipCountOf("中"))
    }

    @Test
    fun twoCharWordKeepsFourSlots() {
        assertEquals(4, CandidateChipBudget.minChipCount(2))
        assertEquals(4, CandidateChipBudget.minChipCountOf("你好"))
    }

    @Test
    fun threeAndFourCharWordsKeepThreeSlots() {
        assertEquals(3, CandidateChipBudget.minChipCount(3))
        assertEquals(3, CandidateChipBudget.minChipCount(4))
        assertEquals(3, CandidateChipBudget.minChipCountOf("天安门"))
        assertEquals(3, CandidateChipBudget.minChipCountOf("万里长城"))
    }

    @Test
    fun fiveCharAndLongerKeepTwoSlots() {
        assertEquals(2, CandidateChipBudget.minChipCount(5))
        assertEquals(2, CandidateChipBudget.minChipCount(12))
        assertEquals(2, CandidateChipBudget.minChipCountOf("中华人民共和国"))
        assertEquals(2, CandidateChipBudget.minChipCountOf("孔夫子旧书网"))
    }

    @Test
    fun emptyTextFallsBackToTheSingleCharBand() {
        // A preedit that has not produced a candidate yet must not crash the strip.
        assertEquals(5, CandidateChipBudget.minChipCountOf(""))
        assertEquals(5, CandidateChipBudget.minChipCount(0))
    }

    @Test
    fun characterCountUsesCodePointsNotUtf16Units() {
        // 4-byte emoji/生僻字占两个 UTF-16 单元，但还是「一个字」。
        assertEquals(5, CandidateChipBudget.minChipCountOf("\uD842\uDF00"))
        assertEquals(5, CandidateChipBudget.minChipCountOf("\uD83D\uDE0A"))
        // 一个 emoji + 一个汉字 = 两个字，进入二字词档位。
        assertEquals(4, CandidateChipBudget.minChipCountOf("\uD83D\uDE0A中"))
    }

    @Test
    fun maxChipWidthSplitsTheStripByLengthBand() {
        // 1200px 的条子在四档里各分到多少宽度。
        assertEquals(240, CandidateChipBudget.maxChipWidth(1200, 5))
        assertEquals(300, CandidateChipBudget.maxChipWidth(1200, 4))
        assertEquals(400, CandidateChipBudget.maxChipWidth(1200, 3))
        assertEquals(600, CandidateChipBudget.maxChipWidth(1200, 2))
    }

    @Test
    fun widerStripGivesEachChipMoreRoom() {
        // 横屏 / 折叠屏展开：同一档位每个 chip 的上限跟着变宽。
        val portrait = CandidateChipBudget.maxChipWidth(1080, 5)
        val landscape = CandidateChipBudget.maxChipWidth(1920, 5)
        assertEquals(216, portrait)
        assertEquals(384, landscape)
        assertEquals(true, landscape > portrait)
    }

    @Test
    fun narrowerStripShrinksEachChip() {
        // 分屏 / 小屏：上限必须跟着收窄，否则一页放不下承诺的最少条数。
        assertEquals(144, CandidateChipBudget.maxChipWidth(720, 5))
        assertEquals(90, CandidateChipBudget.maxChipWidth(360, 4))
    }

    @Test
    fun unmeasuredStripOrIllegalDivisionHasNoCap() {
        // 首帧 width == 0 时调用方跳过收窄，不能算出 0 宽度把候选压没。
        assertEquals(0, CandidateChipBudget.maxChipWidth(0, 5))
        assertEquals(0, CandidateChipBudget.maxChipWidth(-1, 5))
        assertEquals(0, CandidateChipBudget.maxChipWidth(1200, 0))
    }

    @Test
    fun pageCapacityIsRaisedToTheBandMinimum() {
        // 64dp 一个位只算出 3 个，但单字档要求 5 个。
        assertEquals(5, CandidateChipBudget.pageCapacity(3, 5, 12))
        // 二字词档要求 4 个。
        assertEquals(4, CandidateChipBudget.pageCapacity(3, 4, 12))
    }

    @Test
    fun pageCapacityKeepsTheWidthDerivedValueWhenItIsLarger() {
        // 屏幕够大就多显示：宽度算出的容量大时保持不动。
        assertEquals(9, CandidateChipBudget.pageCapacity(9, 2, 12))
        assertEquals(6, CandidateChipBudget.pageCapacity(6, 5, 12))
    }

    @Test
    fun fewerCandidatesThanMinimumLeaveNoHoles() {
        // 只有 3 个候选时不能声明 5 个位置，否则分页器会给出点不出来的空位。
        assertEquals(3, CandidateChipBudget.pageCapacity(0, 5, 3))
        assertEquals(3, CandidateChipBudget.pageCapacity(4, 5, 3))
        assertEquals(1, CandidateChipBudget.pageCapacity(0, 2, 1))
        // 没有候选时保持按宽度算出的容量（上层据此收起候选条）。
        assertEquals(0, CandidateChipBudget.pageCapacity(0, 5, 0))
    }

    @Test
    fun pageMinimumFollowsTheFirstCandidate() {
        assertEquals(5, CandidateChipBudget.pageMinimum(listOf("中", "国", "文")))
        assertEquals(4, CandidateChipBudget.pageMinimum(listOf("你好", "世界")))
        assertEquals(3, CandidateChipBudget.pageMinimum(listOf("天安门")))
        assertEquals(2, CandidateChipBudget.pageMinimum(listOf("中华人民共和国")))
        // 空列表退回单字档，避免除零一类的退化。
        assertEquals(5, CandidateChipBudget.pageMinimum(emptyList()))
    }
}
