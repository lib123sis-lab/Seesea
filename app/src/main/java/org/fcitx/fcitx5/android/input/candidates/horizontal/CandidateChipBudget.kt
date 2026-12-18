/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import kotlin.math.roundToInt
import org.fcitx.fcitx5.android.input.candidates.CandidateStripCapacity

/**
 * v0.5.8 用户反馈：候选条要按候选字数保证「一页至少看见几个」。
 *
 * 用户给的档位（这些是**下限**，屏幕更宽时上层容量仍会给更多条位）：
 *  - 单字候选：至少 5 个
 *  - 二字词：  至少 4 个
 *  - 三/四字： 至少 3 个
 *  - 五字以上：至少 2 个
 *
 * 两个纯算术：字数 -> 一页下限，以及 可用宽度 -> 单个 chip 的上限宽度（避免一个长词
 * 独占整条，把同档位该有的一页条数挤到第二屏）。这里不碰 View / 资源，单测见
 * [CandidateChipBudgetTest]。
 */
internal object CandidateChipBudget {

    /** Shared by the live strip and its read-only settings sample, after side controls. */
    fun visibleCount(
        widthPx: Int,
        pixelsPerDp: Float,
        compact: Boolean,
        firstWord: String,
        count: Int,
        sourceCount: Int = count
    ): Int {
        if (count <= 0) return 0
        val widthDp = if (compact) 48 else CandidateStripCapacity.MIN_CHIP_WIDTH_DP
        val base = CandidateStripCapacity.capacity(
            widthPx, (widthDp * pixelsPerDp).roundToInt(), sourceCount,
            (CandidateStripCapacity.TRAILING_RESERVE_DP * pixelsPerDp).roundToInt()
        )
        return pageCapacity(base, minChipCountOf(firstWord) + if (compact) 1 else 0, count)
    }

    /** 单字候选一页下限。用户写的是「4–5 个」，取上限 5。 */
    const val SINGLE_CHAR_MIN = 5

    /** 二字词一页下限。 */
    const val TWO_CHAR_MIN = 4

    /** 三字 / 四字词一页下限。 */
    const val THREE_FOUR_CHAR_MIN = 3

    /** 五字及以上一页下限。 */
    const val FIVE_PLUS_CHAR_MIN = 2

    /** 按码点（而不是 UTF-16 单元）数候选字数：emoji、生僻字按「一个字」算。 */
    fun minChipCount(codePointCount: Int): Int = when {
        codePointCount <= 1 -> SINGLE_CHAR_MIN
        codePointCount == 2 -> TWO_CHAR_MIN
        codePointCount <= 4 -> THREE_FOUR_CHAR_MIN
        else -> FIVE_PLUS_CHAR_MIN
    }

    /**
     * 候选文字 -> 一页下限。
     *
     * 候选条上的文字带类型前缀（`简`、`✎`）和省略号，调用方传未装饰的候选本体，
     * 否则一个单字会被前缀数成两个字。
     */
    fun minChipCountOf(text: String): Int =
        minChipCount(if (text.isEmpty()) 0 else text.codePointCount(0, text.length))

    /**
     * 单个 chip 的上限宽度（px）：可用宽度 / 该字数档位的一页下限。
     *
     * `availableWidthPx <= 0`（首帧还没布局）或下限非法时返回 0，调用方据此跳过收窄。
     */
    fun maxChipWidth(availableWidthPx: Int, minChipCount: Int): Int {
        if (availableWidthPx <= 0 || minChipCount <= 0) return 0
        return availableWidthPx / minChipCount
    }

    /**
     * 这一帧候选条的一页下限。
     *
     * 同一个 preedit 的候选通常同字数（`ni` 全是单字、`nihao` 全是二字词），用第一条代表
     * 整条；混排（单字 + 整句）时只抬高下限、不会压低按 64dp 算出的容量。
     */
    fun pageMinimum(texts: List<String>): Int = minChipCountOf(texts.firstOrNull().orEmpty())

    /**
     * 一页交给 adapter 的条数：按宽度算出的 [baseCapacity] 与字数下限取大，再夹到实际候选数，
     * 候选不足下限时不留空位（否则分页器会报出点不出来的空格）。
     */
    fun pageCapacity(baseCapacity: Int, minimum: Int, candidateCount: Int): Int {
        val base = baseCapacity.coerceAtLeast(0)
        if (candidateCount <= 0) return base
        val floor = minimum.coerceIn(0, candidateCount)
        return base.coerceAtLeast(floor).coerceAtMost(candidateCount)
    }
}
