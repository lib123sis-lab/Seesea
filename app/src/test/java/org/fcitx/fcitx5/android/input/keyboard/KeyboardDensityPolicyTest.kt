/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardDensityPolicyTest {

    private fun density(
        height: Float,
        width: Float = 411f,
        landscape: Boolean = false,
    ) = KeyboardDensityPolicy.density(height, width, landscape)

    @Test
    fun regularTierHasTheRoomiestMetrics() {
        val dense = density(480f)
        assertEquals(KeyboardDensityPolicy.REGULAR, dense)
        assertEquals(8f, dense.keyVerticalPaddingDp)
        assertEquals(6f, dense.keyGapDp)
        assertEquals(44f, dense.candidateStripMinHeightDp)
        assertFalse(dense.hideNumberRow)
        assertFalse(dense.compactToolbar)
    }

    @Test
    fun regularTierStartsExactlyAt320() {
        assertEquals(KeyboardDensityPolicy.REGULAR, density(320f))
        assertEquals(KeyboardDensityPolicy.COMPACT, density(319.9f))
    }

    @Test
    fun compactTierHasMediumMetrics() {
        val dense = density(300f)
        assertEquals(KeyboardDensityPolicy.COMPACT, dense)
        assertEquals(6f, dense.keyVerticalPaddingDp)
        assertEquals(4f, dense.keyGapDp)
        assertEquals(40f, dense.candidateStripMinHeightDp)
        assertTrue(dense.hideNumberRow)
        assertFalse(dense.compactToolbar)
    }

    @Test
    fun compactTierCovers220UpTo320() {
        assertEquals(KeyboardDensityPolicy.COMPACT, density(220f))
        assertEquals(KeyboardDensityPolicy.COMPACT, density(319f))
    }

    @Test
    fun tightTierStartsBelow220() {
        assertEquals(KeyboardDensityPolicy.TIGHT, density(219.9f))
        assertEquals(KeyboardDensityPolicy.TIGHT, density(219f))
    }

    @Test
    fun tightTierHasTheSmallestMetrics() {
        val dense = density(180f)
        assertEquals(KeyboardDensityPolicy.TIGHT, dense)
        assertEquals(4f, dense.keyVerticalPaddingDp)
        assertEquals(3f, dense.keyGapDp)
        assertEquals(36f, dense.candidateStripMinHeightDp)
        assertTrue(dense.hideNumberRow)
        assertTrue(dense.compactToolbar)
    }

    @Test
    fun landscapeDropsRegularDownToCompact() {
        assertEquals(KeyboardDensityPolicy.COMPACT, density(480f, landscape = true))
        assertEquals(KeyboardDensityPolicy.COMPACT, density(320f, landscape = true))
    }

    @Test
    fun landscapeDropsCompactDownToTight() {
        assertEquals(KeyboardDensityPolicy.TIGHT, density(300f, landscape = true))
        assertEquals(KeyboardDensityPolicy.TIGHT, density(220f, landscape = true))
    }

    @Test
    fun landscapeNeverGoesBelowTight() {
        assertEquals(KeyboardDensityPolicy.TIGHT, density(180f, landscape = true))
        assertEquals(KeyboardDensityPolicy.TIGHT, density(219f, landscape = true))
        assertEquals(KeyboardDensityPolicy.TIGHT, density(0f, landscape = true))
    }

    @Test
    fun landscapeIsNeverDenserThanPortrait() {
        var height = 0f
        while (height <= 700f) {
            val portrait = density(height)
            val landscape = density(height, landscape = true)
            assertTrue(
                "landscape must not keep more vertical padding than portrait at $height dp",
                landscape.keyVerticalPaddingDp <= portrait.keyVerticalPaddingDp
            )
            assertTrue(
                "landscape must not keep a taller candidate strip than portrait at $height dp",
                landscape.candidateStripMinHeightDp <= portrait.candidateStripMinHeightDp
            )
            height += 5f
        }
    }

    @Test
    fun extremeAspectRatiosDoNotCrash() {
        // 800x200：又宽又矮的横屏分屏，高度已经是极紧凑档。
        assertEquals(KeyboardDensityPolicy.TIGHT, density(200f, width = 800f, landscape = true))
        // 200x800：又窄又高的竖屏窗口，宽度仍然够一行 26 键。
        assertEquals(KeyboardDensityPolicy.REGULAR, density(800f, width = 200f))
        // 2000x120：超宽条，不应抛异常。
        assertEquals(KeyboardDensityPolicy.TIGHT, density(120f, width = 2000f, landscape = true))
        // 120x2000：极窄的侧边分屏，退回极紧凑档。
        assertEquals(KeyboardDensityPolicy.TIGHT, density(2000f, width = 120f))
    }

    @Test
    fun metricsAreMonotonicallyNonIncreasingAsHeightShrinks() {
        var previous = density(700f)
        var height = 700f
        while (height >= 60f) {
            val current = density(height)
            assertTrue(
                "padding must not grow when the height shrinks ($height dp)",
                current.keyVerticalPaddingDp <= previous.keyVerticalPaddingDp
            )
            assertTrue(
                "gap must not grow when the height shrinks ($height dp)",
                current.keyGapDp <= previous.keyGapDp
            )
            assertTrue(
                "candidate strip must not grow when the height shrinks ($height dp)",
                current.candidateStripMinHeightDp <= previous.candidateStripMinHeightDp
            )
            previous = current
            height -= 10f
        }
    }

    @Test
    fun widthDoesNotChangeTheTierWhileItIsUsable() {
        for (height in floatArrayOf(600f, 300f, 150f)) {
            val reference = density(height, width = 411f)
            for (width in floatArrayOf(200f, 240f, 900f, 1280f)) {
                assertEquals(
                    "width $width must not change the tier at $height dp",
                    reference,
                    density(height, width = width)
                )
            }
        }
    }

    @Test
    fun narrowPaneFallsBackToTightRegardlessOfHeight() {
        assertEquals(KeyboardDensityPolicy.TIGHT, density(600f, width = 199f))
        assertEquals(KeyboardDensityPolicy.TIGHT, density(600f, width = 120f))
        // 恰好 200dp 仍然可用，不触发回退。
        assertEquals(KeyboardDensityPolicy.REGULAR, density(600f, width = 200f))
    }

    @Test
    fun degenerateHeightsFallBackSafely() {
        assertEquals(KeyboardDensityPolicy.TIGHT, density(0f))
        assertEquals(KeyboardDensityPolicy.TIGHT, density(-40f))
        assertEquals(KeyboardDensityPolicy.TIGHT, density(Float.NEGATIVE_INFINITY))
        assertEquals(KeyboardDensityPolicy.TIGHT, density(Float.NaN))
        // 无穷大的可用高度说明调用方还没量出来，取最宽松的档位不会崩。
        assertEquals(KeyboardDensityPolicy.REGULAR, density(Float.POSITIVE_INFINITY))
        // 非正/NaN 宽度不应触发窄窗回退。
        assertEquals(KeyboardDensityPolicy.REGULAR, density(600f, width = -1f))
        assertEquals(KeyboardDensityPolicy.REGULAR, density(600f, width = Float.NaN))
    }

    @Test
    fun tiersStayOrderedForEveryHeight() {
        var height = 0f
        while (height <= 700f) {
            val dense = density(height)
            assertTrue(dense.candidateStripMinHeightDp >= 36f)
            assertTrue(dense.keyVerticalPaddingDp >= 4f)
            assertTrue(dense.candidateStripMinHeightDp <= 44f)
            assertTrue(dense.keyVerticalPaddingDp <= 8f)
            height += 7.5f
        }
    }
}
