// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyGesturePolicyTest {
    @Test fun directionScalesWithDensityAndRejectsJitterAndDiagonals() {
        for (scale in listOf(1f, 2.75f, 4f)) {
            fun move(dx: Int, dy: Int, preciseX: Boolean = false) =
                KeyGesturePolicy.direction(dx * scale, dy * scale, scale, preciseX)
            assertNull(move(23, 0))
            assertNull(move(0, 23))
            assertNull(move(-26, -26))
            assertNull(move(24, -30))
            assertEquals(KeyGesture.UP, move(5, -24))
            assertEquals(KeyGesture.DOWN, move(-8, 27))
            assertEquals(KeyGesture.LEFT, move(-24, 6))
            assertEquals(KeyGesture.RIGHT, move(25, 0))
            assertNull(move(9, 2, true))
            assertEquals(KeyGesture.LEFT, move(-10, 0, true))
            assertEquals(KeyGesture.RIGHT, move(10, 5, true))
            assertNull(move(0, -10, true))
        }
    }

    @Test fun eachDiagonalWinsOnlyInItsConfiguredQuadrant() {
        for ((quadrant, dx, dy) in listOf(
            Triple(KeyGesture.UP_LEFT, -24, -24), Triple(KeyGesture.UP_RIGHT, 24, -24),
            Triple(KeyGesture.DOWN_LEFT, -24, 24), Triple(KeyGesture.DOWN_RIGHT, 24, 24)
        )) {
            for (density in listOf(1f, 2.75f, 4f)) {
                val x = dx * density
                val y = dy * density
                val gestures = setOf(quadrant)
                assertEquals(quadrant, KeyGesturePolicy.diagonalLane(x, y, gestures))
                assertEquals(quadrant, KeyGesturePolicy.direction(x, y, density, false, gestures))
                assertNull(KeyGesturePolicy.direction(-x, y, density, false, gestures))
                assertNull(KeyGesturePolicy.direction(x, -y, density, false, gestures))
                assertNull(KeyGesturePolicy.direction(x * 0.75f, y * 0.75f, density, true, gestures))
                assertEquals(quadrant, KeyGesturePolicy.direction(x, y / 2, density, true, gestures))
                assertNull(KeyGesturePolicy.diagonalLane(-x, y, gestures))
                assertNull(KeyGesturePolicy.diagonalLane(x, -y, gestures))
                assertNull(KeyGesturePolicy.diagonalLane(x, y / 3, gestures))
            }
        }
    }

    @Test fun pendingDiagonalDoesNotMoveTheCaretOrDeleteButUnboundPathsRemainNative() {
        val diagonal = setOf(KeyGesture.UP_LEFT)
        assertEquals(KeyGesture.UP_LEFT, KeyGesturePolicy.diagonalLane(-13f, -9f, diagonal))
        assertNull(KeyGesturePolicy.direction(-13f, -9f, 1f, true, diagonal))
        assertEquals(KeyGesture.UP_LEFT, KeyGesturePolicy.direction(-20f, -15f, 1f, true, diagonal))
        assertEquals(KeyGesture.LEFT, KeyGesturePolicy.direction(-13f, -9f, 1f, true))
        assertEquals(KeyGesture.LEFT, KeyGesturePolicy.direction(-13f, 9f, 1f, true, diagonal))
        assertEquals(KeyGesture.LEFT, KeyGesturePolicy.direction(-13f, -2f, 1f, true, diagonal))
        assertEquals(KeyGesture.UP, KeyGesturePolicy.direction(-19f, -30f, 1f, true))
        assertEquals(KeyGesture.UP_LEFT, KeyGesturePolicy.direction(-19f, -30f, 1f, true, diagonal))
        assertNull(KeyGesturePolicy.diagonalLane(0f, -24f, diagonal))
    }

    @Test fun doubleTimeIsIndependentOfLongPressAndExpiresWithoutAnotherDown() {
        assertEquals(260L, KeyGesturePolicy.DOUBLE_TAP_MS)
        for (gap in listOf(259L, 261L)) {
            val queue = TypingPressOrder()
            val key = Any()
            val output = StringBuilder()
            fun tap(at: Long) = queue.begin().customTap(key, at, KeyGesturePolicy.DOUBLE_TAP_MS,
                { true }, { output.append('s') }, { output.append('d') })
            val first = requireNotNull(tap(0))
            queue.startGesture()
            queue.beforeDown(key)
            val second = tap(gap)
            first.run()
            second?.run()
            assertEquals(if (gap < 260L) "d" else "ss", output.toString())
        }
    }

    @Test fun keysAreIdentifiedBeforeLabelsChange() {
        fun ids(rows: List<List<KeyDef>>, layout: String) =
            rows.flatten().map { requireNotNull(KeyCustomizer.keyId(it, layout)) }
        val nine = ids(NineKeySentenceKeyboard.Layout, "pinyin_9")
        assertEquals((1..9).map { "n$it" }, nine.filter { it.matches(Regex("n[1-9]")) })
        assertEquals(listOf("comma", "world", "space", "dot", "enter"), nine.takeLast(5))
        assertEquals(nine.size, nine.distinct().size)
        val numbers = ids(NumberKeyboard.Layout, "numbers")
        assertEquals((0..9).map { it.toString() }, numbers.filter { it.toIntOrNull() != null }.sorted())
        assertEquals(numbers.size, numbers.distinct().size)
        assertEquals("num7", KeyCustomizer.keyId(SymbolKey("7"), "pinyin_26"))
        assertEquals("m", KeyCustomizer.keyId(AlphabetKey("M", "、"), "pinyin_26"))
        assertEquals("ü", KeyCustomizer.keyId(SymbolKey("Ü"), "de"))
        assertEquals("丨", KeyCustomizer.keyId(SymbolKey("丨  竖"), "stroke"))
    }
}
