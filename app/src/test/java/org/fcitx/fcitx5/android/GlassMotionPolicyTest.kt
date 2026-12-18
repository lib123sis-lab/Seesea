// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.data.theme.GlassPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassMotionPolicyTest {
    @Test fun motionStopsWhenGlassDisabledPowerSavingOrAnimationsDisabled() {
        assertTrue(GlassPolicy.motionActive(GlassPolicy.active(true, false, 31), true, true))
        assertFalse(GlassPolicy.motionActive(GlassPolicy.active(false, false, 31), true, true))
        assertFalse(GlassPolicy.motionActive(GlassPolicy.active(true, true, 31), true, true))
        assertFalse(GlassPolicy.motionActive(GlassPolicy.active(true, false, 30), true, true))
        assertFalse(GlassPolicy.motionActive(true, false, true))
        assertFalse(GlassPolicy.motionActive(true, true, false))
    }

    @Test fun dialogBlurRequiresBothGlassAndSystemSupport() {
        assertTrue(GlassPolicy.dialogBlurActive(true, true))
        assertFalse(GlassPolicy.dialogBlurActive(true, false))
        assertFalse(GlassPolicy.dialogBlurActive(false, true))
        assertFalse(GlassPolicy.dialogBlurActive(false, false))
    }

    @Test fun detachedBlurCallbackCannotPreventReactivationOnAttach() {
        assertFalse(GlassPolicy.dialogBlurActive(true, true, false))
        assertTrue(GlassPolicy.dialogBlurActive(true, true, true))
        assertFalse(GlassPolicy.dialogBlurActive(true, false, true))
        assertFalse(GlassPolicy.dialogBlurActive(false, true, true))
    }
}
