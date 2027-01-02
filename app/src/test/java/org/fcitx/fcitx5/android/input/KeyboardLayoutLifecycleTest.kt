// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLayoutLifecycleTest {
    @Test fun reuseRequiresBothViewsAndMatchingStyle() {
        val lifecycle = KeyboardLayoutLifecycle()
        lifecycle.begin()
        assertFalse(lifecycle.canReuse(true, true, true, 1, "zh-CN"))
        lifecycle.applied(1, "zh-CN")
        assertTrue(lifecycle.canReuse(true, true, true, 1, "zh-CN"))
        assertFalse(lifecycle.canReuse(true, false, true, 1, "zh-CN"))
        assertFalse(lifecycle.canReuse(true, true, false, 1, "zh-CN"))
        assertFalse(lifecycle.canReuse(true, true, true, 2, "zh-CN"))
        lifecycle.begin()
        assertFalse(lifecycle.canReuse(true, true, true, 1, "zh-CN"))
    }

    @Test fun aLanguageRoundTripMustNotReuseOldToolLabels() {
        val lifecycle = KeyboardLayoutLifecycle()
        for (tag in listOf("zh-CN", "en", "zh-CN", "zh-TW", "zh-CN")) {
            assertFalse(lifecycle.canReuse(true, true, true, 1, tag))
            lifecycle.begin()
            lifecycle.applied(1, tag)
            assertTrue(lifecycle.canReuse(true, true, true, 1, tag))
        }
    }

    @Test fun disposalRejectsLateCompletion() {
        val lifecycle = KeyboardLayoutLifecycle()
        lifecycle.begin()
        assertFalse(lifecycle.canReuse(false, true, true, 1, "zh-CN"))
        lifecycle.applied(1, "zh-CN")
        assertFalse(lifecycle.canReuse(true, true, true, 1, "zh-CN"))
    }
}
