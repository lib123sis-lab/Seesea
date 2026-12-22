// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.*
import org.junit.Test
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeGridSize

class KeyboardInkTimingTest {
    @Test fun adaptivePauseKeepsSlowStrokesTogetherButSplitsAfterBreak() {
        val strokes = listOf(0L, 300L, 600L, 1100L, 2100L).map {
            OverlaySegmentation.Stroke(emptyList(), it, it)
        }
        assertEquals(400L, OverlaySegmentation.pauseMs(strokes.take(2)))
        assertEquals(680L, OverlaySegmentation.pauseMs(strokes.take(3)))
        assertEquals(listOf(4, 1), OverlaySegmentation.segment(strokes, 0f).map { it.strokes.size })
    }

    @Test fun skipUnavailableOrExpensivePreviews() {
        assertFalse(KeyboardInkTiming.preview(1, false))
        assertFalse(KeyboardInkTiming.preview(4, true))
        assertTrue(KeyboardInkTiming.preview(4, false))
        assertFalse(KeyboardInkTiming.preview(51, false))
    }
    @Test fun pauseAdaptsOnlyWithinBounds() {
        fun timing(gap: Long) = KeyboardInkTiming.settle((0..3).map { longArrayOf(it * gap) })
        assertEquals(550L, KeyboardInkTiming.settle(emptyList()))
        assertEquals(550L, timing(90))
        assertEquals(850L, timing(350))
        assertEquals(1100L, timing(850))
    }
    @Test fun inkKeepsLeaderAndOnlyPromotesRecognizedWords() {
        assertEquals(listOf("海", "上海", "每", "梅", "上梅"),
            KeyboardInkTiming.combine(listOf("海","每","梅"),listOf("上海","上梅","上海")) { it == "上海" })
        assertTrue(KeyboardInkTiming.combine(emptyList(),emptyList()) { true }.isEmpty())
    }
    @Test fun candidateSizeFollowsWindowWidthAndUserScale() {
        val typography = org.fcitx.fcitx5.android.input.candidates.CandidateTypography
        assertEquals(18f, typography.sizeSp(300, 1f), 0f)
        assertEquals(20f, typography.sizeSp(380, 1f), 0f)
        assertEquals(21f * 1.15f, typography.sizeSp(680, 1.15f), 0f)
    }

    @Test fun tabletGalleryWidths() {
        assertEquals(listOf(3,3,4,5,6,8), listOf(360,540,600,800,1024,1280).map(ThemeGridSize::columns))
    }
}
