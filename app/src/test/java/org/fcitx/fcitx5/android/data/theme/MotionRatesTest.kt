// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import org.junit.Assert.*
import org.junit.Test

class MotionRatesTest {
    @Test fun reversingTideKeepsAllThreeMeshesInRange() {
        for (frame in 0..1500) {
            val phase = WaterClock.phase(WaterClock.transport(frame / 30.0), 2.1)
            assertTrue(phase >= 0 && phase < 1.0 / 3)
        }
    }

    @Test fun ebbAndFloodHaveOppositeVelocityAndContinuousSlack() {
        val t = WaterClock.CYCLE / 4
        fun x(s: Double) = WaterClock.transport(s)
        assertEquals(0.0, x(t * 4), 1e-10)
        assertEquals(x(t - .01), x(t + .01), 1e-10)
        assertTrue(x(.1) > x(0.0) && x(2*t + .1) < x(2*t))
    }

    @Test fun equatorialJetsDriftEastWithFasterSouthPeak() {
        val bands = AtmosphericBands.forBody("Jupiter")
        assertTrue(bands[2].y < 0 && bands[3].y > 0)
        assertTrue(bands[3].rate > bands[2].rate && bands[2].rate > 1)
        assertEquals(1.4, (bands[3].rate - 1) / (bands[2].rate - 1), 1e-9)
        assertTrue(AtmosphericBands.forBody("Earth").all { it.rate == 1.0 })
    }
}
