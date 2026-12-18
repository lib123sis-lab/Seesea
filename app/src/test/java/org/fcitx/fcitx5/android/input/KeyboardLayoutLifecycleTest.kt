// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLayoutLifecycleTest {
    @Test fun reuseRequiresBothViewsAndMatchingStyle() {
        val lifecycle = KeyboardLayoutLifecycle()
        lifecycle.begin()
        assertFalse(lifecycle.canReuse(true, true, true, 1))
        lifecycle.applied(1)
        assertTrue(lifecycle.canReuse(true, true, true, 1))
        assertFalse(lifecycle.canReuse(true, false, true, 1))
        assertFalse(lifecycle.canReuse(true, true, false, 1))
        assertFalse(lifecycle.canReuse(true, true, true, 2))
        lifecycle.begin()
        assertFalse(lifecycle.canReuse(true, true, true, 1))
    }

    @Test fun disposalRejectsLateCompletion() {
        val lifecycle = KeyboardLayoutLifecycle()
        lifecycle.begin()
        assertFalse(lifecycle.canReuse(false, true, true, 1))
        lifecycle.applied(1)
        assertFalse(lifecycle.canReuse(true, true, true, 1))
    }
}
