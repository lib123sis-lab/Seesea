// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.data.theme.ContrastCheck
import org.junit.Assert.*
import org.junit.Test

class SettingsPaletteTest {
    @Test fun sameThemeCanChangeAndResetItsAccent() {
        val theme = ThemePreset.MaterialLight
        val green = 0xff006a35.toInt()
        val blue = 0xff1e389d.toInt()
        fun palette(color: Int?) = SettingsPalette.resolve(theme, dark = false, primaryColor = color)
        val initial = palette(null)
        val first = palette(green)
        val second = palette(blue)
        assertEquals(green, first.accent)
        assertEquals(blue, second.accent)
        assertNotEquals(initial, first)
        assertNotEquals(first.soft, second.soft)
        assertNotEquals(first.surface, second.surface)
        assertEquals(initial, palette(null))
        // A tap on the original hue must still replace a character theme's fixed primary.
        assertNotEquals(initial, palette(theme.accentKeyBackgroundColor))
    }

    @Test fun customSwatchesRemainExactWhileDayAndNightTextRemainsReadable() {
        for (dark in listOf(true, false)) for (tablet in listOf(true, false)) {
            for (color in listOf(-1, -0x1000000, 0xfffeeebe.toInt(), 0xff000d22.toInt(), 0xff777777.toInt())) {
                val palette = SettingsPalette.resolve(ThemePreset.PixelLight, dark, tablet, color)
                assertEquals(color, palette.primaryColor)
                assertEquals(255, palette.surface ushr 24)
                assertTrue(ContrastCheck.isReadable(palette.accent, palette.surface))
                val card = if (dark) 0xff263243.toInt() else 0xffeff5ff.toInt()
                assertTrue(ContrastCheck.isReadable(palette.menuTone(palette.accent, card), card))
            }
        }
    }

    @Test fun amoledRetainsBlackTabletSurfaceAndTheSelectedHue() {
        val color = 0xfffbf951.toInt()
        val palette = SettingsPalette.resolve(ThemePreset.AMOLEDBlack, true, true, color)
        assertEquals(-0x1000000, palette.surface)
        assertEquals(color, palette.accent)
    }
}
