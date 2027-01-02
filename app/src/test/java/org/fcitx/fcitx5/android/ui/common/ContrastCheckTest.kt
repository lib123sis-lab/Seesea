/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.common

import org.fcitx.fcitx5.android.data.theme.ContrastCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastCheckTest {

    @Test
    fun blackOnWhiteIsTwentyOneToOne() {
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        assertEquals(21.0, ContrastCheck.ratio(black, white), 1e-9)
        assertEquals(21.0, ContrastCheck.ratio(white, black), 1e-9)
        assertTrue(ContrastCheck.isReadable(black, white))
    }

    @Test
    fun sameColorIsOneToOne() {
        val gray = 0xFF808080.toInt()
        assertEquals(1.0, ContrastCheck.ratio(gray, gray), 1e-9)
        assertFalse(ContrastCheck.isReadable(gray, gray))
    }

    @Test
    fun darkGrayOnBlackIsBelowAaThreshold() {
        val darkGray = 0xFF333333.toInt()
        val black = 0xFF000000.toInt()
        val ratio = ContrastCheck.ratio(darkGray, black)
        assertTrue("ratio=$ratio", ratio < 4.5)
        assertFalse(ContrastCheck.isReadable(darkGray, black))
    }

    @Test
    fun whiteOnDarkBlueIsAboveAaThreshold() {
        val white = 0xFFFFFFFF.toInt()
        val darkBlue = 0xFF102A50.toInt()
        val ratio = ContrastCheck.ratio(white, darkBlue)
        assertTrue("ratio=$ratio", ratio > 4.5)
        assertTrue(ContrastCheck.isReadable(white, darkBlue))
    }

    @Test
    fun alphaIsIgnoredSoTranslucentWhiteStillMeasuresAsWhite() {
        // 文档化约定：ARGB 的 alpha 不参与计算，半透明色按不透明 RGB 对待。
        val opaqueWhite = 0xFFFFFFFF.toInt()
        val halfTransparentWhite = 0x80FFFFFF.toInt()
        val fullyTransparentWhite = 0x00FFFFFF.toInt()
        val black = 0xFF000000.toInt()
        assertEquals(21.0, ContrastCheck.ratio(halfTransparentWhite, black), 1e-9)
        assertEquals(
            ContrastCheck.ratio(opaqueWhite, black),
            ContrastCheck.ratio(fullyTransparentWhite, black),
            1e-9
        )
    }
}
