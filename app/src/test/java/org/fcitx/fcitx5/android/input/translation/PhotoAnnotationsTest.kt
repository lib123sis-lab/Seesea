// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.junit.Assert.*
import org.junit.Test

class PhotoAnnotationsTest {
    private fun line(x: Float, y: Float, angle: Float = 0f) = PhotoText.Line(x, y, 180f, 48f, angle)

    @Test fun usesRightThenBelowAndReservesAllSourceLines() {
        val plan = PhotoAnnotations(800, 400, listOf(line(140f, 90f), line(320f, 90f)), 5)
        assertEquals(119, plan.place(0, 120, 50)!!.y)
        assertEquals(415, plan.place(1, 120, 50)!!.x)
    }

    @Test fun protectsTheCornersOfRotatedSigns() {
        val plan = PhotoAnnotations(500, 500, listOf(line(240f, 220f, 45f)), 6)
        val box = requireNotNull(plan.place(0, 110, 42))
        assertTrue(box.x >= 327)
    }

    @Test fun crowdedOrOversizedTextGoesInMargin() {
        val plan = PhotoAnnotations(200, 56, listOf(line(100f, 28f)), 4)
        assertNull(plan.place(0, 80, 20))
        assertNull(plan.place(0, 201, 58))
    }

    @Test fun multipleColumnsDoNotOverlapOrExceedTheCanvas() {
        val lines = List(30) { line(100f + it % 3 * 290, 35f + it / 3 * 112, (it % 6 * 7).toFloat()) }
        val plan = PhotoAnnotations(880, 1100, lines, 5)
        val boxes = lines.indices.mapNotNull { plan.place(it, 76, 31) }
        assertTrue(boxes.size > 8)
        boxes.forEachIndexed { i, box ->
            assertTrue(box.x >= 5 && box.y >= 5 && box.right <= 875 && box.bottom <= 1095)
            assertTrue(boxes.take(i).none { it.overlaps(box, 5) })
        }
    }
}
