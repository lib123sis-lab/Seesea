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

