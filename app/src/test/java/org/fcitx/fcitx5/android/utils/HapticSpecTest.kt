// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticSpecTest {

    @Test
    fun everySceneHasAPattern() {
        HapticSpec.Scene.entries.forEach {
            val pattern = HapticSpec.of(it)
            assertTrue(pattern.durationMs > 0)
            assertTrue(pattern.amplitude > 0)
        }
    }

    @Test
    fun errorIsStrongerThanKey() {
        assertTrue(HapticSpec.of(HapticSpec.Scene.ERROR).amplitude >
            HapticSpec.of(HapticSpec.Scene.KEY).amplitude)
    }

    @Test
    fun lowPowerAndReducedMotionSkipHaptics() {
        assertTrue(HapticSpec.enabled(reducedMotion = false, lowPower = false, userEnabled = true))
        assertFalse(HapticSpec.enabled(reducedMotion = true, lowPower = false, userEnabled = true))
        assertFalse(HapticSpec.enabled(reducedMotion = false, lowPower = true, userEnabled = true))
        assertFalse(HapticSpec.enabled(reducedMotion = false, lowPower = false, userEnabled = false))
    }

    @Test
    fun scenesAreDistinct() {
        assertEquals(HapticSpec.Scene.entries.size, HapticSpec.Scene.entries.map { it.amplitude }.toSet().size)
    }
}