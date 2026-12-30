// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayBarBoundsTest {
    private fun groups(gap: Long, scale: Float, shift: Int = 0, tail: Boolean = true,
                       right: Int = 203): List<Int> {
        var time = 0L
        fun line(x: Int, y: Int, end: Int, bottom: Int): OverlaySegmentation.Stroke {
            val start = time
            time += 168 + gap
            return OverlaySegmentation.Stroke(
                listOf(floatArrayOf(x * scale, y * scale), floatArrayOf(end * scale, bottom * scale)),
                start, start + 168
            )
        }
        val strokes = mutableListOf(line(74, 824, 167, 820), line(44 + shift, 952, right + shift, 950))
        if (tail) {
            strokes += line(289, 860, 487, 859)
            strokes += line(384, 779, 378, 1016)
        }
        return OverlaySegmentation.segment(strokes, 63f * scale).map { it.strokes.size }
    }

    @Test fun twoBarsBeforeTheNextCharacter() {
        for (scale in listOf(.5f, 1f, 2f)) {
            assertEquals(listOf(2, 2), groups(70, scale))
            assertEquals(listOf(2, 2), groups(520, scale))
            assertEquals(listOf(2), groups(70, scale, tail = false))
        }
    }

    @Test fun separateColumnsAndLongPausesStillStartNewGlyphs() {
        assertEquals(listOf(1, 1), groups(70, 1f, shift = 62, tail = false))
        assertEquals(listOf(1, 1), groups(70, 1f, right = 137, tail = false))
        assertEquals(listOf(1, 1), groups(1000, 1f, tail = false))
        assertEquals(listOf(1, 1), groups(520, 1f, tail = false))
    }
}
