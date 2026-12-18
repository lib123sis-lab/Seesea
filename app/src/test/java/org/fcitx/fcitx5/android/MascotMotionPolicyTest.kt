package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.data.theme.MascotMotionPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MascotMotionPolicyTest {
    @Test fun onlyVisibleEnabledCharacterCanMove() {
        assertTrue(MascotMotionPolicy.canAnimate(true, 1, true, true, false, true, true))
        assertFalse(MascotMotionPolicy.canAnimate(false, 1, true, true, false, true, true))
        assertTrue(MascotMotionPolicy.canAnimate(true, 2, true, true, false, true, true))
        assertFalse(MascotMotionPolicy.canAnimate(true, 3, true, true, false, true, true))
        assertFalse(MascotMotionPolicy.canAnimate(true, 1, false, true, false, true, true))
        assertFalse(MascotMotionPolicy.canAnimate(true, 1, true, false, false, true, true))
        assertFalse(MascotMotionPolicy.canAnimate(true, 1, true, true, true, true, true))
        assertFalse(MascotMotionPolicy.canAnimate(true, 1, true, true, false, false, true))
        assertFalse(MascotMotionPolicy.canAnimate(true, 1, true, true, false, true, false))
    }
}
