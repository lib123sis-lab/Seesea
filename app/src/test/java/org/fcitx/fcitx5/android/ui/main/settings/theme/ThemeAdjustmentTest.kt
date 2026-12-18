// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeAdjustmentTest {
    @Test fun photosAndPresetsShareOneSetOfControls() {
        assertEquals(ThemeAdjustment.entries.toList(), ThemeAdjustment.available(true, 31))
        assertEquals(listOf(ThemeAdjustment.TONE, ThemeAdjustment.OPACITY, ThemeAdjustment.CORNERS),
            ThemeAdjustment.available(true, 30))
        assertEquals(listOf(ThemeAdjustment.TONE), ThemeAdjustment.available(false, 35))
    }
}
