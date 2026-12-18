// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsGlyphsTest {
    @Test fun symbolControlsKeepSystemGlyphsWithoutOverridingText() {
        assertTrue(SettingsGlyphs.useSystem("‹"))
        assertTrue(SettingsGlyphs.useSystem("⋮"))
        assertFalse(SettingsGlyphs.useSystem("中"))
        assertFalse(SettingsGlyphs.useSystem("A+"))
        assertFalse(SettingsGlyphs.useSystem(null))
    }
}
