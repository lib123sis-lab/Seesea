// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitRowGeometryTest {
    @Test fun cycleWrapsInSettingsOrder() {
        val choices = CompactKeyboard.Mode.entries
        assertEquals(listOf("FULL", "ONE_HAND", "HANDED", "FLOATING"), choices.map { it.name })
        assertEquals(choices.drop(1) + choices.first(), choices.map(CompactKeyboard::next))
    }

    @Test fun eachRowKeepsEveryKeyAndACenteredGap() {
        for (width in listOf(320, 360, 411, 600, 720, 1200, 2600)) {
            for (count in 2..14) {
                val left = IntArray(count)
                val right = IntArray(count)
                assertTrue(SplitRowGeometry.place(width, 0, 1f, FloatArray(count) { 1f / count }, -1, left, right))
                assertEquals(0, left.first())
                assertEquals(width, right.last())
                assertTrue(left.indices.all { left[it] < right[it] })
                val middle = (count + 1) / 2
                assertTrue(kotlin.math.abs(left[middle] + right[middle - 1] - width) <= 1)
                for (i in 1 until count) {
                    if (i == middle) assertTrue(left[i] - right[i-1] > 20)
                    else assertEquals(left[i], right[i-1])
                }
            }
        }
    }

    @Test fun twoSpacesHaveIndependentHitBoxesAndHiddenKeysReserveNothing() {
        val sizes = floatArrayOf(.15f, .1f, -1f, 0f, .10f, .15f, 0f)
        val start = IntArray(7)
        val end = IntArray(7)
        assertTrue(SplitRowGeometry.place(1000, 0, 2f, sizes, 3, start, end))
        assertEquals(start[2], end[2])
        assertEquals(end[1], start[3])
        assertEquals(start[4], end[6])
        assertTrue(end[3] < 500 && start[6] > 500)
        // With a 95 px gap, the left half has 452 px and the right half has 453.
        // Check both boundaries and the allocation of the odd pixel explicitly.
        assertEquals(452, end[3])
        assertEquals(547, start[6])
        assertEquals(226, end[3] - start[3])
        assertEquals(227, end[6] - start[6])
        assertTrue(SplitRowGeometry.place(1012, 0, 2f, sizes, 3, start, end))
        assertEquals(96, start[6] - end[3])
        assertEquals(229, end[6] - start[6])
        assertEquals(229, end[3] - start[3])
    }

    @Test fun nineKeySideStripIsOutsideTheRowButInsideTheKeyboard() {
        val start = IntArray(4)
        val end = IntArray(4)
        assertTrue(SplitRowGeometry.place(880, 120, 2f, floatArrayOf(.28f,.28f,.28f,.16f), -1, start, end))
        assertEquals(452, end[1] + 120)
        assertEquals(547, start[2] + 120)
        assertEquals(95, start[2] - end[1])
        assertEquals(880, end[3])
        assertEquals(0, start[0])
    }
}
