// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GradientFlowTest {
    @Test fun pathsRemainOnTheDeckAndLoopContinuouslyInEveryDirection() {
        for (dx in -1..1) for (dy in -1..1) {
            if (dx == 0 && dy == 0) continue
            val flow = GradientFlow("AuroraLight", dx.toFloat(), dy.toFloat())
            flow.sample(0.0)
            val x0 = flow.x
            val y0 = flow.y
            for (step in 1..400) {
                val x = flow.x
                val y = flow.y
                flow.sample(flow.period * step / 400)
                assertTrue(flow.x in 0f..1f && flow.y in 0f..1f)
                assertTrue(abs(x - flow.x) < .008f && abs(y - flow.y) < .008f)
            }
            assertEquals(x0, flow.x, .00001f)
            assertEquals(y0, flow.y, .00001f)
        }
    }

    @Test fun presetTimingIsDeterministicAndIndependentOfFrameRate() {
        val typing = GradientFlow("GroveDark", 0f, 1f)
        val preview = GradientFlow("GroveDark", 0f, 1f)
        val other = GradientFlow("GlacierLight", 0f, 1f)
        for (i in 0..20) typing.sample(i * .05)
        preview.sample(1.0)
        other.sample(1.0)
        assertEquals(typing.x, preview.x, 0f)
        assertEquals(typing.y, preview.y, 0f)
        assertTrue(typing.x != other.x || typing.y != other.y)
        preview.sample(1.0 + preview.period / 2)
        assertEquals(1f - typing.x, preview.x, .00001f)
        assertEquals(1f - typing.y, preview.y, .00001f)
    }

    @Test fun motionIsVisibleWithinAShortGlanceAtEveryPhaseAndPresetSpeed() {
        // Consecutive final characters cover all eight periods and both directions.
        for (suffix in 'a'..'p') {
            val flow = GradientFlow("Preset$suffix", 0f, 1f)
            for (step in 0 until 40) {
                val start = flow.period * step / 40
                flow.sample(start)
                val x = flow.x
                val y = flow.y
                flow.sample(start + .75)
                val travel = kotlin.math.hypot(flow.x - x, flow.y - y)
                assertTrue("period ${flow.period}, step $step: $travel", travel in 0.16f..0.34f)
            }
        }
    }
}
