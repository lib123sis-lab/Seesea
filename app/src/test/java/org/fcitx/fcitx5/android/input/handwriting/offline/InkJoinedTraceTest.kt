// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.*
import org.junit.Test

class InkJoinedTraceTest {
    private fun stroke(vararg values: Int) = values.toList().chunked(2).map {
        floatArrayOf(it[0].toFloat(), it[1].toFloat())
    }.toTypedArray()

    private fun boundary(strokes: List<Array<FloatArray>>) = InkLineSegments.ends(strokes)?.first() ?: -1

    @Test fun separationNeedsTwoFullClusters() {
        val left = listOf(stroke(0,50,80,50),stroke(40,0,40,100))
        val right = listOf(stroke(105,50,190,50),stroke(145,0,145,100))
        assertEquals(2, boundary(left + right))
        val far = listOf(stroke(210,50,290,50),stroke(250,0,250,100))
        assertEquals(listOf(2,4,6), InkLineSegments.ends(left+right+far).toList())
        assertEquals(-1, boundary(left + left))
        assertEquals(-1, boundary(left))
        assertEquals(-1, boundary(left + listOf(stroke(145,0,145,1),stroke(154,2,180,4))))
        assertFalse(JoinedTrace.erratic(left + right))
        assertNull(JoinedTrace.split(left))
    }

    @Test fun oneStrokeGlyphBetweenTwoCharactersMayTouchBothEdges() {
        val first = listOf(stroke(0,50,80,50), stroke(40,0,40,100))
        val joined = listOf(stroke(79,0,155,0,155,99,79,99,79,0))
        val last = listOf(stroke(154,50,234,50), stroke(194,0,194,100), stroke(164,15,224,15))
        assertEquals(listOf(2,3,6), InkLineSegments.ends(first + joined + last).toList())
        // A single wide two-part glyph must still pass the short-line gap check.
        assertEquals(-1, boundary(first + listOf(stroke(85,50,147,50),stroke(115,0,115,100))))
    }

    @Test fun wideLinesExtendOnlyTheFinalCutLimit() {
        fun line(count: Int, spacing: Int = 100, width: Int = 80) = (0 until count).flatMap { index ->
            val x = index * spacing
            listOf(stroke(x, 50, x + width, 50), stroke(x + width / 2, 0, x + width / 2, 100))
        }
        for (count in 2..12) {
            assertArrayEquals(IntArray(count) { 2 * (it + 1) }, InkLineSegments.ends(line(count)))
        }
        assertNull(InkLineSegments.ends(line(13)))
        assertNull(InkLineSegments.ends(line(7, spacing = 80, width = 62)))
    }

    @Test fun splitRetainsOriginalPointOrder() {
        val trace = stroke(0,0,80,0,10,10,90,30,15,45,85,45,15,100,100,100)
        val parts = requireNotNull(JoinedTrace.split(listOf(trace)))
        assertTrue(parts.size >= 3)
        assertEquals(trace.toList(),parts.flatMap { it.toList() })
        assertFalse(JoinedTrace.erratic(listOf(trace)))
        assertFalse(JoinedTrace.erratic(listOf(stroke(0,0,0,1,0,2,0,3,0,4,0,5,0,6,0,7))))
        assertTrue(JoinedTrace.erratic(listOf(stroke(0,0,100,100,10,10,95,95,0,50,100,80,0,10,95,5))))
    }
}

