// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import org.fcitx.fcitx5.android.input.toolbar.LiftTools
import org.junit.Assert.*
import org.junit.Test

class ThemeTintTest {
    private val blue = 0xff416dc9.toInt()
    private val gold = 0xffdda746.toInt()
    private fun rgb(color: Int) = IntArray(3) { color ushr (16 - 8 * it) and 255 }
    @Test fun neutralSwatchesKeepTheirOriginalColor() {
        for (color in listOf(blue, gold, -1, -16777216)) {
            assertEquals(color, ThemeTint(color).adjustedColor())
        }
    }

    @Test fun activeShortcutKeepsContrastAgainstTheActualTintedSurface() {
        val original = ThemePreset.MaterialDark
        val theme = Theme.Runtime(original)
        val fallback = LiftTools.shortcutInk(theme)
        assertEquals(fallback, LiftTools.shortcutInk(theme, selected = true))
        val contrast = org.fcitx.fcitx5.android.ui.common.ContrastCheck
        for (color in listOf(blue, gold, -1, -0x1000000, 0xff777777.toInt())) {
            for (gray in 0..255) {
                val surface = (gray * 0x010101) or -0x1000000
                theme.update(original.copy(backgroundColor = surface), color)
                assertEquals(fallback, LiftTools.shortcutInk(theme))
                val icon = LiftTools.shortcutInk(theme, selected = true)
                assertTrue(contrast.isReadable(icon, theme.backgroundColor))
                if (contrast.isReadable(color, theme.backgroundColor)) assertEquals(color, icon)
                assertEquals(255, icon ushr 24)
            }
        }
        theme.update(original)
        assertEquals(fallback, LiftTools.shortcutInk(theme, selected = true))
    }

    @Test fun editsStayOnTheirOwnSwatchEvenWhenHuesAreVeryClose() {
        val active = ThemeTint(blue)
        val palette = listOf(active, ThemeTint(blue + 1, 100), ThemeTint(blue, -100))
        val style = KeycapStyle(tints = palette, primaryColorIndex = 0)
        assertEquals(blue, style.primaryColor)
        assertNotEquals(blue, style.copy(primaryColorIndex = 2).primaryColor)
        assertNull(style.copy(primaryColorIndex = 3).primaryColor)
        assertNull(style.copy(primaryColorIndex = -1).primaryColor)
    }

    @Test fun actionFillUsesSelectedRgbAndPreservesSourceOpacity() {
        val style = KeycapStyle(tints = listOf(ThemeTint(gold)), primaryColorIndex = 0)
        for (alpha in listOf(0x55, 0x88, 0xff)) {
            val base = (alpha shl 24) or (blue and 0xffffff)
            val result = style.keyColor(base, -1, accent = true)
            assertEquals(alpha, result ushr 24)
            assertEquals(gold and 0xffffff, result and 0xffffff)
            assertEquals(base, style.copy(primaryColorIndex = -1).keyColor(base, -1, accent = true))
        }
    }

    @Test fun keyStylingDoesNotApplyThePaletteTwice() {
        val palette = listOf(ThemeTint(blue, 100, -90), ThemeTint(gold, -80, 70))
        for (index in -1..1) {
            val style = KeycapStyle(tints = palette, primaryColorIndex = index)
            for (key in listOf(blue, blue + 1, gold, -1, -16777216)) {
                assertEquals(key, style.keyColor(key, -1))
                assertEquals(-1, style.readableInk(-1, key, gold))
            }
        }
    }

    @Test fun clearingKeycapsDoesNotRecolorTheOrdinaryPhotoLegends() {
        val style = KeycapStyle(tints = listOf(ThemeTint(gold)), primaryColorIndex = 0)
        for (opacity in 0..100) {
            val adjusted = style.copy(opacity = opacity)
            assertEquals(blue, adjusted.readableInk(blue, -1, -16777216))
        }
    }

    @Test fun chromaDoesNotShiftNeutrals() {
        val gray = 0xff808080.toInt()
        assertEquals(gray, ThemeTint(gray, rich = 100).adjustedColor())
        assertEquals(1, rgb(ThemeTint(blue, rich = -100).adjustedColor()).distinct().size)
        val vivid = rgb(ThemeTint(blue, rich = 100).adjustedColor())
        assertTrue(vivid[2] - vivid[0] > rgb(blue)[2] - rgb(blue)[0])
    }

    @Test fun boardExtremesAndRestorationStayWithinTheChosenPalette() {
        for (color in listOf(gold, blue, -16777216, -1)) {
            val low = ThemeTint(color, -100, -100)
            val high = ThemeTint(color, 100, -100)
            assertTrue(rgb(low.adjustedColor()).first() < rgb(high.adjustedColor()).first())
            assertEquals(low.adjustedColor(), ThemeTint(color, -500, -500).adjustedColor())
            assertEquals(255, high.adjustedColor() ushr 24)
            val style = KeycapStyle(tints = listOf(low, high), primaryColorIndex = 1)
            assertEquals(high.adjustedColor(), KeycapStyle.fromState(style.toState()).primaryColor)
        }
    }

    @Test fun sampleMergesCloseColoursAndIgnoresClearPixels() {
        assertTrue(ThemeTint.dominant(intArrayOf(0, 0x00ffffff)).isEmpty())
        val merged = ThemeTint.dominant(intArrayOf(0, blue, blue, blue + 0x030303, gold))
        assertEquals(listOf(blue + 0x010101, gold), merged)
        val many = ThemeTint.dominant(intArrayOf(blue, gold, -1, 0xff000000.toInt(), 0xff36d58a.toInt()))
        assertEquals(4, many.size)
        assertTrue(many.all { it ushr 24 == 255 })
        assertEquals(listOf(blue), ThemeTint.dominant(IntArray(500) { if (it == 0) gold else blue }))
    }

    @Test fun changingOnlyAccentNotifiesAllKeyboardSelectionsOnceAndResetRestoresDistinctRoles() {
        val original = ThemePreset.MaterialLight
        val theme = Theme.Runtime(original)
        val seen = mutableListOf<Int>()
        theme.bind(theme) { _, current -> seen.add(current.genericActiveBackgroundColor) }
        theme.update(original, gold)
        assertEquals(gold, theme.accentKeyBackgroundColor)
        assertEquals(gold, theme.genericActiveBackgroundColor)
        assertEquals(original.keyPressHighlightColor ushr 24, theme.keyPressHighlightColor ushr 24)
        assertEquals(gold and 0xffffff, theme.keyPressHighlightColor and 0xffffff)
        theme.update(original, gold)
        theme.update(original, blue)
        theme.update(original)
        assertEquals(listOf(original.genericActiveBackgroundColor, gold, blue, original.genericActiveBackgroundColor), seen)
        assertEquals(original.accentKeyBackgroundColor, theme.accentKeyBackgroundColor)
        assertEquals(original.accentKeyTextColor, theme.accentKeyTextColor)
        assertEquals(original.keyPressHighlightColor, theme.keyPressHighlightColor)
        assertNull(theme.accent)
    }

    @Test fun themeColorPropagatesToSurfacesWithoutRecoloringLabelsOrModifyingArtwork() {
        val runtime = Theme.Runtime(ThemePreset.MaterialLight)
        for (theme in listOf(ThemePreset.PixelLight, ThemePreset.MaterialDark, ThemePreset.TransparentLight)) {
            fun surfaces(t: Theme) = listOf(t.backgroundColor, t.keyboardColor, t.barColor, t.keyBackgroundColor,
                t.altKeyBackgroundColor, t.spaceBarColor, t.popupBackgroundColor, t.clipboardEntryColor)
            val original = surfaces(theme)
            runtime.update(theme, gold)
            assertSame(theme, runtime.source)
            val warm = surfaces(runtime)
            runtime.update(theme, blue)
            val cool = surfaces(runtime)
            for (i in original.indices) {
                assertEquals(original[i] ushr 24, warm[i] ushr 24)
                assertEquals(original[i] ushr 24, cool[i] ushr 24)
                if (original[i] ushr 24 == 0) assertEquals(original[i], cool[i])
            }
            if (theme != ThemePreset.TransparentLight) {
                assertNotEquals(warm[3], cool[3])
                assertNotEquals(warm[4], cool[4])
                assertNotEquals(warm[6], cool[6])
                assertNotEquals(warm[2], cool[2])
            }
            runtime.update(theme, gold)
            assertEquals(warm, surfaces(runtime))
            assertEquals(theme.altKeyTextColor, runtime.altKeyTextColor)
            assertEquals(theme.candidateTextColor, runtime.candidateTextColor)
            assertEquals(theme.keyTextColor, runtime.keyTextColor)
            runtime.update(theme)
            assertEquals(original, surfaces(runtime))
        }
    }

    @Test fun gradientsAndOnlyRealArtworkNeedTheSharedBackdrop() {
        val plain = ThemePreset.MaterialLight
        val runtime = Theme.Runtime(plain)
        assertFalse(runtime.separateDeck)
        runtime.update(plain.copy(gradientColors = listOf(blue)))
        assertFalse(runtime.separateDeck)
        runtime.update(plain.copy(gradientColors = listOf(blue, gold)), gold)
        assertTrue(runtime.hasGradient)
        assertTrue(runtime.separateDeck)
        runtime.update(plain)
        assertFalse(runtime.hasGradient)
    }

    @Test fun activeAndActionRolesKeepTheirOwnAlphaAndReadableLabels() {
        val theme = ThemePreset.MaterialLight.copy(
            accentKeyBackgroundColor = 0x77554433,
            genericActiveBackgroundColor = 0xbb445566.toInt()
        )
        val runtime = Theme.Runtime(theme)
        for (color in listOf(-1, -0x1000000, blue, gold, 0xff757575.toInt(), 0xff808080.toInt())) {
            runtime.update(theme, color)
            assertEquals(0x77, runtime.accentKeyBackgroundColor ushr 24)
            assertEquals(0xbb, runtime.genericActiveBackgroundColor ushr 24)
            assertTrue(org.fcitx.fcitx5.android.ui.common.ContrastCheck.isReadable(runtime.accentKeyTextColor, color))
            assertTrue(org.fcitx.fcitx5.android.ui.common.ContrastCheck.isReadable(runtime.genericActiveForegroundColor, color))
        }
    }
}
