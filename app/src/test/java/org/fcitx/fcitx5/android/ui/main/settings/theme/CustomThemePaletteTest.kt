// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.data.theme.ContrastCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomThemePaletteTest {

    private fun alpha(color: Int) = (color ushr 24) and 0xff
    private fun red(color: Int) = (color shr 16) and 0xff
    private fun blue(color: Int) = color and 0xff

    @Test
    fun bluePhotoTintsBothKeycapsAndKeepsFiftyFivePercentDepth() {
        val photo = IntArray(64 * 64) { 0xff2b6cb0.toInt() }
        val palette = CustomThemePalette.derive(photo)

        assertFalse(palette.fallback)
        assertEquals(0x8c, alpha(palette.light.keyBackground))
        assertEquals(0x8c, alpha(palette.dark.keyBackground))
        assertTrue(blue(palette.light.keyBackground) > red(palette.light.keyBackground))
        assertTrue(blue(palette.dark.keyBackground) >= red(palette.dark.keyBackground))
        assertTrue(ContrastCheck.ratio(palette.light.keyText, palette.light.keyBackground) >= 3.0)
        assertTrue(ContrastCheck.ratio(palette.dark.keyText, palette.dark.keyBackground) >= 3.0)
    }

    @Test
    fun midTonePhotoKeepsReadableCandidatesAndAccent() {
        val photo = IntArray(64 * 64) { 0xff6f8f5a.toInt() }
        val palette = CustomThemePalette.derive(photo)

        assertFalse(palette.fallback)
        assertTrue(
            ContrastCheck.ratio(palette.light.candidateText, palette.light.barColor) >= 3.0
        )
        assertTrue(
            ContrastCheck.ratio(palette.dark.candidateText, palette.dark.barColor) >= 3.0
        )
        assertTrue(ContrastCheck.ratio(palette.light.accentText, palette.light.accentBackground) >= 3.0)
        assertTrue(ContrastCheck.ratio(palette.dark.accentText, palette.dark.accentBackground) >= 3.0)
    }

    @Test
    fun emptyOrExtremePhotoFallsBackToNeutralPalette() {
        assertEquals(CustomThemePalette.fallback(), CustomThemePalette.derive(IntArray(0)))

        val checkerboard = IntArray(64 * 64) { index ->
            if ((index / 8 + index % 8) % 2 == 0) 0xff000000.toInt() else 0xffffffff.toInt()
        }
        assertEquals(CustomThemePalette.fallback(), CustomThemePalette.derive(checkerboard))

        assertEquals(CustomThemePalette.fallback(), CustomThemePalette.derive(IntArray(64) { 0x00000000 }))
        assertEquals(CustomThemePalette.fallback(), CustomThemePalette.derive(IntArray(64) { 0xffffffff.toInt() }))
    }

    @Test
    fun fallbackPaletteAlwaysHasReadableKeyText() {
        val palette = CustomThemePalette.fallback()
        assertTrue(palette.fallback)
        for (variant in listOf(palette.light, palette.dark)) {
            assertTrue(ContrastCheck.ratio(variant.keyText, variant.keyBackground) >= 3.0)
            assertTrue(ContrastCheck.ratio(variant.candidateText, variant.barColor) >= 3.0)
        }
    }

    @Test
    fun applyingPaletteKeepsThemeIdentityAndBackground() {
        val original = ThemePreset.TransparentDark.deriveCustomBackground("stable-id", "crop.png", "src.png")
        val variant = CustomThemePalette.fallback().light
        val updated = CustomThemePalette.applyTo(original, variant)

        assertEquals(original.name, updated.name)
        assertEquals(original.isDark, updated.isDark)
        assertEquals(original.backgroundImage, updated.backgroundImage)
        assertEquals(variant.keyBackground, updated.keyBackgroundColor)
        assertEquals(variant.keyText, updated.keyTextColor)
        assertEquals(variant.accentBackground, updated.accentKeyBackgroundColor)
        assertNotEquals(original.keyBackgroundColor, updated.keyBackgroundColor)
    }
}
