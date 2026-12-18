/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.theme

import org.fcitx.fcitx5.android.design.MotionSpec

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F5: the reduced-motion policy must treat low-RAM devices like the user's "disable animation"
 * switch, and must keep normal devices animating when neither gate is active.
 */
class MotionSpecTest {

    @Test
    fun lowRamDeviceDisablesMotion() {
        assertTrue(MotionSpec.reduced(preference = false, systemScale = 1f, lowRam = true))
    }

    @Test
    fun preferenceDisablesMotion() {
        assertTrue(MotionSpec.reduced(preference = true, systemScale = 1f, lowRam = false))
    }

    @Test
    fun zeroSystemScaleDisablesMotion() {
        assertTrue(MotionSpec.reduced(preference = false, systemScale = 0f, lowRam = false))
    }

    @Test
    fun normalDeviceKeepsMotion() {
        assertFalse(MotionSpec.reduced(preference = false, systemScale = 1f, lowRam = false))
        assertFalse(MotionSpec.reduced(preference = false, systemScale = 0.5f, lowRam = false))
    }
}
