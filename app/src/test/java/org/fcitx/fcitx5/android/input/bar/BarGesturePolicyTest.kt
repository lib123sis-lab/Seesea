// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.TapSequence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarGesturePolicyTest {
    @Test fun feedbackFollowsTheTouchedToolbarOrLiftControl() {
        for (id in listOf("liftL", "liftR", "dots", "expand", "t-more", "t-voice", "t-layout")) {
            assertTrue(BarGesturePolicy.isToolKey(KeyRef("bar", id)))
        }
        for (id in listOf("words", "liftHandle", "heightHandle")) {
            assertFalse(BarGesturePolicy.isToolKey(KeyRef("bar", id)))
        }
        assertFalse(BarGesturePolicy.isToolKey(KeyRef("handwriting", "center")))
        assertFalse(BarGesturePolicy.isToolKey(KeyRef("nine", "side")))
    }

    @Test fun unconfiguredAndDisabledMultiTapsDoNotDelayControls() {
        assertFalse(BarGesturePolicy.multiTapEnabled(emptyMap()))
        assertFalse(BarGesturePolicy.multiTapEnabled(mapOf(KeyGesture.TAP to KeyBinding.Text("一"),
            KeyGesture.HOLD to KeyBinding.Original(KeyGesture.TAP), KeyGesture.DOUBLE to KeyBinding.Off,
            KeyGesture.taps(8) to KeyBinding.Off)))
        assertTrue(BarGesturePolicy.multiTapEnabled(mapOf(KeyGesture.DOUBLE to KeyBinding.Tool("voice"))))
        assertTrue(BarGesturePolicy.multiTapEnabled(mapOf(KeyGesture.taps(12) to KeyBinding.Text("十二"))))
    }

    @Test fun characterNativeDoubleIsDeferredUntilTheCustomizedRunEnds() {
        val gesture = KeyGesture.taps(5)
        val sequence = TapSequence(mapOf(gesture to KeyBinding.Text("五")), nativeDouble = true)
        repeat(4) { assertTrue(sequence.tap().isEmpty()) }
        assertEquals(listOf(gesture), sequence.tap())
        repeat(2) { assertTrue(sequence.tap().isEmpty()) }
        assertEquals(listOf(KeyGesture.DOUBLE), sequence.flush())
    }

    @Test fun onlyStationaryActionsCanBeAssignedToAHandle() {
        val rules = mapOf<KeyGesture, KeyBinding>(
            KeyGesture.TAP to KeyBinding.Text("tap"),
            KeyGesture.DOUBLE to KeyBinding.Off,
            KeyGesture.HOLD to KeyBinding.Tool("voice"),
            KeyGesture.taps(9) to KeyBinding.Text("nine"),
            KeyGesture.UP_RIGHT to KeyBinding.Text("diagonal"),
            KeyGesture.DOWN to KeyBinding.Tool("clipboard"),
            KeyGesture.LEFT to KeyBinding.Text("left"),
            KeyGesture.STAY to KeyBinding.Original(KeyGesture.TAP)
        )
        val allowed = BarGesturePolicy.handleBindings(rules)
        assertEquals(setOf(KeyGesture.TAP, KeyGesture.HOLD, KeyGesture.taps(9)), allowed.keys)
        val taps = TapSequence(allowed)
        repeat(8) { assertTrue(taps.tap().isEmpty()) }
        assertEquals(listOf(KeyGesture.taps(9)), taps.tap())
    }

    @Test fun diagonalResizesAndFastFlicksCannotBeRecognizedAsClicks() {
        fun moved(x: Float, y: Float, dragSlop: Int) =
            BarGesturePolicy.handleMoved(x, y, tapSlop = 8, dragSlop = dragSlop)
        assertFalse(moved(2f, 3f, 4))
        assertFalse(moved(-4f, 6f, 12))
        // The lift handle may begin dragging within the system tap threshold.
        assertTrue(moved(0f, -4f, 4))
        assertTrue(moved(3f, 4f, 4))
        assertTrue(moved(9f, 0f, 12))
        assertTrue(moved(10f, -12f, 12))
        assertTrue(moved(-12f, 12f, 12))
    }

    @Test fun movesNeedDistanceAndAnUnambiguousDirection() {
        fun move(x: Int, y: Int) = BarGesturePolicy.direction(x.toFloat(), y.toFloat(), 18f)
        assertNull(move(0, -17))
        assertNull(move(40, -42))
        assertEquals(KeyGesture.UP, move(4, -18))
        assertEquals(KeyGesture.DOWN, move(6, 24))
        assertEquals(KeyGesture.LEFT, move(-32, 9))
        assertEquals(KeyGesture.RIGHT, move(31, -4))
    }

    @Test fun customDiagonalsWinBeforeCardinalsAndToolsOnlyWhenAssigned() {
        val diagonals = setOf(KeyGesture.UP_LEFT, KeyGesture.UP_RIGHT, KeyGesture.DOWN_LEFT, KeyGesture.DOWN_RIGHT)
        fun direction(x: Int, y: Int) = BarGesturePolicy.direction(x.toFloat(), y.toFloat(), 18f, diagonals)
        assertEquals(KeyGesture.UP_LEFT, direction(-30, -24))
        assertEquals(KeyGesture.UP_RIGHT, direction(23, -33))
        assertEquals(KeyGesture.DOWN_LEFT, direction(-25, 30))
        assertEquals(KeyGesture.DOWN_RIGHT, direction(30, 33))
        assertNull(direction(18, -19))
        assertEquals(KeyGesture.RIGHT, BarGesturePolicy.direction(30f, -24f, 18f))
        assertFalse(BarGesturePolicy.slidesToTools(direction(23, -33), diagonals, true))
        assertTrue(BarGesturePolicy.slidesToTools(KeyGesture.RIGHT, emptySet(), true))
        assertFalse(BarGesturePolicy.slidesToTools(KeyGesture.RIGHT, setOf(KeyGesture.RIGHT), true))
    }

    @Test fun onlyAnAssignedUpReplacesSlideSelection() {
        assertTrue(BarGesturePolicy.slidesToTools(KeyGesture.UP, emptySet()))
        assertTrue(BarGesturePolicy.slidesToTools(KeyGesture.UP, setOf(KeyGesture.HOLD)))
        assertFalse(BarGesturePolicy.slidesToTools(KeyGesture.UP, setOf(KeyGesture.UP)))
        assertTrue(BarGesturePolicy.slidesToTools(KeyGesture.UP, setOf(KeyGesture.TAP)))
        assertFalse(BarGesturePolicy.slidesToTools(KeyGesture.RIGHT, emptySet()))
        assertFalse(BarGesturePolicy.slidesToTools(null, emptySet()))
    }

    @Test fun menuPagesWithoutAnOrphanButtonOnCompactAndFloatingKeyboards() {
        assertEquals(8, BarGesturePolicy.columns(354, 8, 42))
        assertEquals(4, BarGesturePolicy.columns(314, 8, 42))
        assertEquals(5, BarGesturePolicy.columns(340, 9, 42))
        assertEquals(3, BarGesturePolicy.columns(170, 9, 42))
        assertEquals(4, BarGesturePolicy.columns(7 * 42, 8, 42))
        assertEquals(2, BarGesturePolicy.columns(3 * 42, 7, 42))
        assertEquals(1, BarGesturePolicy.columns(36, 8, 42))
        assertEquals(1, BarGesturePolicy.columns(1200, 1, 42))
    }

    @Test fun aStraightSwipeKeepsToolsOpenAndReturningToTheRowSelectsOne() {
        fun selection(x: Float, y: Float, rtl: Boolean = false) =
            BarGesturePolicy.toolIndex(x, y, 240, 48, 5, rtl)
        assertEquals(-1, selection(-22f, -30f)) // dots swipe to preedit
        assertEquals(-1, selection(-1f, 20f)) // back over dots
        assertEquals(-1, selection(40f, -1f))
        assertEquals(-1, selection(40f, 48f))
        assertEquals(-1, selection(240f, 24f)) // speaker or expand button
        assertEquals(0, selection(0f, 0f))
        assertEquals(1, selection(48f, 16f))
        assertEquals(4, selection(239.5f, 47f))
        assertEquals(4, selection(0f, 24f, rtl = true))
        assertEquals(0, selection(222f, 24f, rtl = true))
        assertEquals(-1, BarGesturePolicy.toolIndex(0f, 0f, 0, 48, 0, false))
    }
}
