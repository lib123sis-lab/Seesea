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

    @Test fun fallsBackToAlignedPlacementWhenTheCentreWouldHideAPrice() {
        val title = PhotoText.Line(200f, 40f, 370f, 58f, 0f)
        val price = PhotoText.Line(195f, 104f, 84f, 35f, 0f)
        val planner = PhotoAnnotations(410, 190, listOf(title, price), 5)
        val label = requireNotNull(planner.place(0, 110, 39))
        assertEquals(15, label.x)
        assertEquals(74, label.y)
    }

    @Test fun protectsTheCornersOfRotatedSigns() {
        val plan = PhotoAnnotations(500, 500, listOf(line(240f, 220f, 45f)), 6)
        val box = requireNotNull(plan.place(0, 110, 42))
        assertTrue(box.x >= 327)
    }

    @Test fun variedGeometryProtectsTiltedTextAndPriceColumns() {
        // Independent bounding boxes from the four transformed corners.
        val random = kotlin.random.Random(78169)
        repeat(120) { page ->
            val cols = 1 + page % 3
            val width = random.nextInt(870, 1601)
            val height = random.nextInt(940, 1581)
            val regions = mutableListOf<PhotoText.Line>()
            repeat(cols) { col ->
                repeat(8) { row ->
                    val cell = width.toFloat() / cols
                    val y = (row + .5f) * height / 8
                    val angle = random.nextInt(-13, 14).toFloat()
                    val w = random.nextDouble(.28, .52).toFloat() * cell
                    regions.add(PhotoText.Line((col + .31f) * cell, y, w, 42f, angle))
                    regions.add(PhotoText.Line((col + .87f) * cell, y + random.nextInt(-6,7), 52f, 36f, angle))
                }
            }
            val blockers = regions.map { line ->
                val radians = Math.toRadians(line.degrees.toDouble())
                val corners = List(4) { i ->
                    val x = (if (i and 1 == 0) 1 else -1) * line.width / 2
                    val y = (if (i and 2 == 0) 1 else -1) * line.height / 2
                    (line.cx + x * kotlin.math.cos(radians) - y * kotlin.math.sin(radians)) to
                        (line.cy + y * kotlin.math.cos(radians) + x * kotlin.math.sin(radians))
                }
                doubleArrayOf(corners.minOf { it.first }, corners.minOf { it.second },
                    corners.maxOf { it.first }, corners.maxOf { it.second })
            }.toMutableList()
            val planner = PhotoAnnotations(width,height,regions,4)
            var placed = 0
            for (row in regions.indices step 2) {
                val box = planner.place(row, random.nextInt(52, 142),random.nextInt(20,44)) ?: continue
                placed++
                assertTrue(box.x >= 4 && box.y >= 4 && box.right <= width-4 && box.bottom <= height-4)
                assertTrue(blockers.none { b -> box.x < b[2] && box.right > b[0] &&
                    box.y < b[3] && box.bottom > b[1] })
                blockers.add(doubleArrayOf(box.x.toDouble(),box.y.toDouble(),box.right.toDouble(),box.bottom.toDouble()))
            }
            assertTrue("no inline annotation in layout $page", placed > 0)
        }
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
