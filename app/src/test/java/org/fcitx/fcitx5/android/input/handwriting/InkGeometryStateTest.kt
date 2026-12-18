// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.*
import org.junit.Test

class InkGeometryStateTest {
    @Test fun rotationThroughZeroAndBarToggleKeepThePage() {
        val page = InkGeometryState()
        assertNull(page.resize(600, 300, 100, 2f))
        assertNull(page.resize(600, 400, 0, 2f))
        assertNull(page.resize(0, 0, 0, 2f))
        assertEquals(2f to .5f, page.resize(1200, 200, 0, 2f))
        assertEquals(.5f to 2f, page.resize(600, 300, 100, 2f))
        assertEquals(.5f to .5f, page.resize(600, 300, 100, 4f))
    }

    @Test fun broadPalmsRequireEvidenceOnBothAxes() {
        assertTrue(InkGeometryState.palm(250f, 180f, 2f))
        assertFalse(InkGeometryState.palm(250f, 18f, 2f))
        assertFalse(InkGeometryState.palm(0f, 0f, 2f))
    }

    @Test fun longTracesRetainPairedSamplesAndEndpoints() {
        val ink = mutableListOf<FloatArray>()
        val times = mutableListOf<Long>()
        repeat(5000) {
            InkGeometryState.compact(ink, times)
            ink.add(floatArrayOf(it.toFloat(), 0f))
            times.add(it.toLong())
            assertTrue(ink.size <= InkGeometryState.MAX_SAMPLES)
        }
        assertEquals(0L, times.first())
        assertEquals(4999L, times.last())
        assertEquals(ink.map { it.first().toLong() }, times)
    }
}
