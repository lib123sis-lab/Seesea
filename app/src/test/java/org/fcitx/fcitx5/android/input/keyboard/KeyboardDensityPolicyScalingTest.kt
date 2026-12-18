/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G26 接线后的缩放规则：档位 -> 键高 / 字面 / 行重叠。
 *
 * 这些是纯函数，JVM 上直接跑，不需要 layout inflation。
 */
class KeyboardDensityPolicyScalingTest {

    private fun density(height: Float, width: Float = 411f, landscape: Boolean = false) =
        KeyboardDensityPolicy.density(height, width, landscape)

    @Test
    fun regularTierKeepsEverythingUntouched() {
        val regular = density(480f)
        assertEquals(1f, KeyboardDensityPolicy.keyLabelScale(regular))
        assertEquals(0f, KeyboardDensityPolicy.rowOverlapDp(regular))
        // 正常全屏：键高原样返回，逐像素和历史版本一致
        assertEquals(96, KeyboardDensityPolicy.scaledKeyHeight(96, regular))
        assertEquals(48, KeyboardDensityPolicy.scaledKeyHeight(48, regular))
    }

    @Test
    fun compactTierShrinksSlightly() {
        val compact = density(300f)
        assertEquals(KeyboardDensityPolicy.COMPACT, compact)
        assertEquals(0.92f, KeyboardDensityPolicy.keyLabelScale(compact))
        assertEquals(1f, KeyboardDensityPolicy.rowOverlapDp(compact))
        // 96px * 94% = 90.24 -> 四舍五入 90
        assertEquals(90, KeyboardDensityPolicy.scaledKeyHeight(96, compact))
    }

    @Test
    fun tightTierShrinksMost() {
        val tight = density(180f)
        assertEquals(KeyboardDensityPolicy.TIGHT, tight)
        assertEquals(0.85f, KeyboardDensityPolicy.keyLabelScale(tight))
        assertEquals(2f, KeyboardDensityPolicy.rowOverlapDp(tight))
        // 100px * 88% = 88
        assertEquals(88, KeyboardDensityPolicy.scaledKeyHeight(100, tight))
    }

    @Test
    fun landscapeAlwaysLowersAtLeastOneTier() {
        val portrait = density(480f, landscape = false)
        val landscape = density(480f, landscape = true)
        assertEquals(KeyboardDensityPolicy.REGULAR, portrait)
        assertEquals(KeyboardDensityPolicy.COMPACT, landscape)
        assertTrue(
            KeyboardDensityPolicy.keyLabelScale(landscape) <
                KeyboardDensityPolicy.keyLabelScale(portrait)
        )
        assertTrue(
            KeyboardDensityPolicy.rowOverlapDp(landscape) >
                KeyboardDensityPolicy.rowOverlapDp(portrait)
        )
    }

    @Test
    fun unmeasuredOrInvalidBaseHeightYieldsZero() {
        val tight = density(180f)
        assertEquals(0, KeyboardDensityPolicy.scaledKeyHeight(0, tight))
        assertEquals(0, KeyboardDensityPolicy.scaledKeyHeight(-24, tight))
        assertEquals(0, KeyboardDensityPolicy.scaledKeyHeight(0, KeyboardDensityPolicy.REGULAR))
    }

    @Test
    fun scaledHeightNeverCollapsesToZero() {
        val tight = density(180f)
        // 1px 的键高已经被压到极限，缩放后仍要有 1px，不能让行折叠成一条线
        assertEquals(1, KeyboardDensityPolicy.scaledKeyHeight(1, tight))
        assertEquals(1, KeyboardDensityPolicy.scaledKeyHeight(1, KeyboardDensityPolicy.COMPACT))
    }

    @Test
    fun oversizedBaseHeightClampsToIntMax() {
        val tight = density(180f)
        val clamped = KeyboardDensityPolicy.scaledKeyHeight(Int.MAX_VALUE, tight)
        // Long 中间计算后截断：2147483647 * 88 / 100 = 1889785609，仍在 Int 范围内
        assertEquals(1889785609, clamped)
    }

    @Test
    fun tiersAreOrderedByAggressiveness() {
        val regular = KeyboardDensityPolicy.REGULAR
        val compact = KeyboardDensityPolicy.COMPACT
        val tight = KeyboardDensityPolicy.TIGHT
        assertTrue(
            KeyboardDensityPolicy.keyLabelScale(regular) >
                KeyboardDensityPolicy.keyLabelScale(compact)
        )
        assertTrue(
            KeyboardDensityPolicy.keyLabelScale(compact) >
                KeyboardDensityPolicy.keyLabelScale(tight)
        )
        assertTrue(
            KeyboardDensityPolicy.rowOverlapDp(regular) <
                KeyboardDensityPolicy.rowOverlapDp(compact)
        )
        assertTrue(
            KeyboardDensityPolicy.rowOverlapDp(compact) <
                KeyboardDensityPolicy.rowOverlapDp(tight)
        )
        assertTrue(
            KeyboardDensityPolicy.scaledKeyHeight(200, regular) >
                KeyboardDensityPolicy.scaledKeyHeight(200, compact)
        )
        assertTrue(
            KeyboardDensityPolicy.scaledKeyHeight(200, compact) >
                KeyboardDensityPolicy.scaledKeyHeight(200, tight)
        )
    }
}
