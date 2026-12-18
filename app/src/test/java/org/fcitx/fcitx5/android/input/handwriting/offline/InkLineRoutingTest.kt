// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InkLineRoutingTest {
    @Test fun wideGlyphRecoveryExcludesSeparatedCharacters() {
        fun line(start: Float) = InkLayout.analyze(listOf(
            arrayOf(floatArrayOf(0f, 0f), floatArrayOf(65f, 100f)),
            arrayOf(floatArrayOf(start, 0f), floatArrayOf(150f, 100f)),
        )).lines.single()
        assertTrue(line(66f).compactWideGlyph())
        assertFalse(line(85f).compactWideGlyph())
    }

    @Test fun descendingStemRequiresLongStraightDownwardTrace() {
        fun stem(vararg ys: Float) = InkLayout.Line(listOf(
            Array(ys.size) { floatArrayOf(20f + it, ys[it]) },
        )).descendingStem()
        assertTrue(stem(0f, 30f, 60f))
        assertFalse(stem(0f, 8f))
        assertFalse(stem(60f, 0f))
        assertFalse(stem(0f, 40f, 10f, 60f))
    }

    @Test fun shallowSingleStrokeDoesNotBecomeTextAtLargeScales() {
        for (scale in listOf(0.5f, 1f, 2f)) {
            val stroke = arrayOf(floatArrayOf(75f * scale, 464f * scale), floatArrayOf(923f * scale, 468f * scale))
            assertFalse(InkLayout.analyze(listOf(stroke)).multi)
        }
        val joined = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(110f, 60f), floatArrayOf(220f, 0f))
        assertTrue(InkLayout.analyze(listOf(joined)).multi)
    }
}
