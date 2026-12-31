// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement.Rect
import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutProfiles.Snapshot
import org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing
import org.junit.Assert.*
import org.junit.Test

class KeyboardDeckSizingTest {
    private val sizing = KeyboardDeckSizing { it }
    private val size = KeyboardViewportSizing.resolve(400, 400, 400, 800, 800, 30, 0, 0)

    @Test fun collapsedToolbarKeepsLiftAndSearchRespectsBottomGestureSpace() {
        for (hidden in listOf(false, true)) {
            val bands = KeyboardDeckSizing.Bands(400, 10, 48, 12, 0, hidden)
            val result = sizing.docked(size, bands, 800, 100, search = true, voice = false)
            assertEquals(42, result.lift)
            assertEquals(240, result.panel)
            assertEquals(34, sizing.docked(size, bands, 800, 0, true, false).lift)
        }
    }

    @Test fun voiceControlsReplaceToolbarAndLeaveRoomForKeys() {
        val bands = KeyboardDeckSizing.Bands(400, 10, 48, 12, 250, true)
        val voice = sizing.docked(size, bands, 800, 100, search = false, voice = true)
        assertEquals(20, voice.lift)
        assertEquals(370, voice.panel)
        assertEquals(400, voice.panel + voice.lift + bands.inset)
    }

    @Test fun floatingShortViewportPreservesHandleBeforeCroppingKeys() {
        val bands = KeyboardDeckSizing.Bands(210, 10, 48, 0, 5, false)
        val result = sizing.floating(size, bands, preedit = 20, savedHeightDp = 200)
        assertEquals(0, result.lift)
        assertEquals(24, result.handle)
        assertEquals(108, result.panel)
    }

    @Test fun floatingResizeUsesReleasePositionEvenIfLastMovementWasCoalesced() {
        val resize = KeyboardResize.Floating(6, 852f, 12f, Snapshot(), Rect(0f, 0f, 864f, 804f))
        fun move(action: Int, x: Float, y: Float) {
            if (resize.acceptsPosition(action, 1)) {
                resize.latest = org.fcitx.fcitx5.android.input.adaptive.FloatingKeyboardPlacement.resize(
                    resize.bounds, resize.edges, resize.dx(x), resize.dy(y), 1080f, 0f, 2400f, 300f, 200f
                )
            }
        }
        val up = android.view.MotionEvent.ACTION_UP
        assertFalse(resize.acceptsPosition(up, 1))
        assertTrue(resize.begin(796f, 39f, 1, 8))
        move(android.view.MotionEvent.ACTION_MOVE, 796f, 39f)
        assertEquals(Rect(0f, 27f, 808f, 804f), resize.latest)
        assertFalse(resize.acceptsPosition(up, 2))
        assertFalse(resize.acceptsPosition(android.view.MotionEvent.ACTION_CANCEL, 1))
        move(up, 680f, 96f)
        assertEquals(Rect(0f, 84f, 692f, 804f), resize.latest)
    }

    @Test fun resizeArmsOnlyForOnePointerBeyondSlopAndUsesOriginalCoordinates() {
        val resize = KeyboardResize.Floating(2, 20f, 30f, Snapshot(), Rect(0f, 0f, 400f, 200f))
        assertFalse(resize.begin(22f, 24f, 1, 8))
        assertFalse(resize.begin(24f, 24f, 2, 8))
        assertFalse(resize.active)
        assertTrue(resize.begin(24f, 24f, 1, 8))
        assertEquals(4f, resize.dx(24f), 0f)
        assertEquals(-6f, resize.dy(24f), 0f)
        assertTrue(resize.active)
    }
}
