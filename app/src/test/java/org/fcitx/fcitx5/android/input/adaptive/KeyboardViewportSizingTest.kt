/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.adaptive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F4: a resized IME viewport (split screen, freeform window, landscape rotation) must bound the
 * keyboard instead of letting it use the full display height and get clipped by the host window.
 */
class KeyboardViewportSizingTest {
    @Test fun widthOnlyLandscapeResizeUsesTheCurrentWindowAndRestoresFullHeight() {
        fun size(width: Int) = KeyboardViewportSizing.resolve(
            1920, width, 1920, 1080, 1080, 70, 180, 90, 1080, 3f
        )
        val full = size(1920)
        assertFalse(size(1575).compact)
        assertTrue(size(1574).compact)
        val split = size(960)
        assertTrue(split.keyboardHeightPx < full.keyboardHeightPx)
        assertTrue(split.sidePaddingPx < full.sidePaddingPx)
        assertEquals(full.keyboardHeightPx, size(1920).keyboardHeightPx)
    }

    @Test fun narrowPanelsFitPhonesWithoutChangingTabletFloatingWidth() {
        assertEquals(280, KeyboardViewportSizing.compactWidthPx(320, 1f))
        assertEquals(288, KeyboardViewportSizing.compactWidthPx(360, 1f))
        assertEquals(864, KeyboardViewportSizing.compactWidthPx(1080, 3f))
        assertEquals(928, KeyboardViewportSizing.compactWidthPx(1600, 2f))
        assertEquals(1120, KeyboardViewportSizing.compactWidthPx(3000, 2f))
        for (density in listOf(1f, 2.75f, 3.5f, 0f, Float.NaN)) {
            for (width in listOf(1, 150, 360, 800, 1216, 2600, Int.MAX_VALUE)) {
                assertTrue(KeyboardViewportSizing.compactWidthPx(width, density) in 1..width)
            }
        }
    }

    @Test
    fun dockedToolReusesLiftAndKeepsExtraPanelHeight() {
        val base = 720
        for (lift in listOf(0, 16, 48, 126)) {
            val keyboard = KeyboardViewportSizing.panelHeightPx(base, lift, false)
            val tool = KeyboardViewportSizing.panelHeightPx(base, lift, true)
            assertEquals(base, keyboard)
            assertEquals(keyboard + lift, tool)
            assertEquals(tool + 200, KeyboardViewportSizing.panelHeightPx(base + 200, lift, true))
        }
    }


    @Test
    fun dictationKeepsTheBottomShortcutsOutsideItsEmbeddedKeyboard() {
        val viewport = 820
        val inset = 24
        val keys = 250
        for (saved in listOf(0, 20, 28, 48, 80)) {
            // Recording, candidates, recovery, recovery with candidates, back to recording.
            for (controls in listOf(76, 124, 126, 174, 76)) {
                val lift = KeyboardViewportSizing.voiceLiftPx(saved, viewport, inset, controls, 120)
                val embedded = KeyboardViewportSizing.dockedKeysHeightPx(
                    viewport, inset + lift, 0, 0, controls, keys
                )
                assertEquals(saved, lift)
                assertEquals(keys, embedded)
                assertEquals(keys + controls, KeyboardViewportSizing.panelHeightPx(
                    embedded + controls, lift, false
                ))
            }
        }
    }

    @Test
    fun compactDictationReservesLiftOnceAndReleasesOnlyTheShortfall() {
        for ((viewport, expectedLift) in listOf(362 to 48, 350 to 36, 310 to 0)) {
            val lift = KeyboardViewportSizing.voiceLiftPx(48, viewport, 20, 174, 120)
            val keys = KeyboardViewportSizing.dockedKeysHeightPx(viewport, 20 + lift, 0, 0, 174, 172)
            assertEquals(expectedLift, lift)
            assertEquals(viewport, keys + lift + 174 + 20)
        }
    }

    @Test
    fun fullscreenKeepsUserHeightPercent() {
        val size = KeyboardViewportSizing.resolve(
            /* displayWidthPx = */ 1080,
            /* measuredImeWidthPx = */ 1080,
            /* configurationWidthPx = */ 1080,
            /* displayHeightPx = */ 2400,
            /* configurationHeightPx = */ 2400,
            /* requestedHeightPercent = */ 30,
            /* requestedSidePaddingPx = */ 12,
            /* requestedBottomPaddingPx = */ 48,
            /* measuredImeHeightPx = */ 2400,
            /* density = */ 2f
        )
        assertFalse(size.compact)
        assertEquals(720, size.keyboardHeightPx)
        assertEquals(48, size.bottomPaddingPx)
    }

    @Test
    fun splitScreenBoundsHeightToViewport() {
        val viewport = 1200
        val size = KeyboardViewportSizing.resolve(
            1080, 1080, 1080,
            2400, 1200,
            40, 12, 48,
            viewport, 2f
        )
        assertTrue(size.compact)
        // 78% of the short viewport is the hard cap; the user's 40% of 2400 must not win.
        assertTrue(size.keyboardHeightPx <= viewport * 78 / 100)
        assertTrue(size.keyboardHeightPx > 0)
        assertTrue(size.bottomPaddingPx <= 1080 * 4 / 100)
    }

    @Test
    fun extremelyShortWindowDropsBottomPadding() {
        val viewport = 300 // < 220dp at density 2
        val size = KeyboardViewportSizing.resolve(
            1080, 1080, 1080,
            2400, 300,
            40, 20, 48,
            viewport, 2f
        )
        assertTrue(size.compact)
        assertTrue(size.tiny)
        assertEquals(0, size.bottomPaddingPx)
        assertTrue(size.keyboardHeightPx <= viewport * 88 / 100)
    }

    @Test
    fun narrowViewportCompactsEvenWhenTall() {
        val size = KeyboardViewportSizing.resolve(
            1080, 600, 1080,
            2400, 2400,
            30, 12, 48,
            2400, 2f
        )
        assertTrue(size.compact)
        assertTrue(size.keyboardHeightPx <= 600 * 82 / 100)
        assertTrue(size.sidePaddingPx <= 600 * 6 / 100)
    }
}
