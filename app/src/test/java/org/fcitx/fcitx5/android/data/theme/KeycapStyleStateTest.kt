// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeycapStyleStateTest {
    @Test fun materialOptionsAreIndependentAcrossPaletteAndGlassChanges() {
        for (bits in 0..63) {
            var style = KeycapStyle()
            for (cap in KeycapProfile.entries.drop(1)) for (i in 0..1) {
                val choice = bits and (1 shl (2 * (cap.id - 1) + i)) != 0
                style = style.copy(profile = cap).withOption(i, choice)
                assertEquals(choice, style.option(i))
            }
            assertEquals(bits, style.capOptions)
            val saved = style.copy(profile = KeycapProfile.DEFAULT, glass = false, opacity = 19,
                roundness = 52, brightness = 130, tints = listOf(ThemeTint(-1)), primaryColorIndex = 0)
            assertEquals(saved, KeycapStyle.fromState(saved.toState()))
            assertEquals(saved, saved.withOption(0, true))
        }
    }

    @Test fun capFormsRestoreWithoutChangingTintOrGlass() {
        for (profile in KeycapProfile.entries) for (glass in listOf(true, false)) {
            val draft = KeycapStyle(profile = profile, glass = glass,
                tints = listOf(ThemeTint(-1)), primaryColorIndex = 0)
            assertEquals(draft, KeycapStyle.fromState(draft.toState()))
        }
        assertEquals(KeycapProfile.DEFAULT, KeycapProfile.fromId(99))
    }

    @Test fun transparentCapsAlwaysHaveAnOpaqueContrastBackground() {
        val deck = 0x8052667a.toInt()
        for (brightness in 0..100) {
            val style = KeycapStyle(glass = false, brightness = brightness)
            val transmission = 255 - style.backdropDimAlpha
            val expected = -0x1000000 or ((0x52 * transmission / 255) shl 16) or
                ((0x66 * transmission / 255) shl 8) or (0x7a * transmission / 255)
            for (opacity in 0..100) {
                val draft = style.copy(opacity = opacity)
                assertEquals(expected, draft.visibleSurface(0, deck, dimDeck = true))
                val surface = draft.visibleSurface(-1, deck, dimDeck = true)
                assertEquals(255, surface ushr 24)
                if (opacity == 0) assertEquals(expected, surface)
                if (opacity == 100) assertEquals(-1, surface)
                assertEquals(255, draft.visibleSurface(0x66776655, deck, dimDeck = false) ushr 24)
            }
        }
    }

    @Test fun brightnessUsesTheFullRangeAndChangesOnlyTheBackdrop() {
        val base = KeycapStyle(opacity = 73, roundness = 41, tints = listOf(ThemeTint(-1)), primaryColorIndex = 0)
        assertEquals(0, base.backdropDimAlpha)
        assertEquals(0, base.backdropLiftAlpha)
        assertEquals(85, base.copy(brightness = 150).backdropLiftAlpha)
        assertEquals(0xff555555.toInt(), base.copy(brightness = 150).visibleSurface(0, 0, dimDeck = true))
        assertEquals(153, base.copy(brightness = 40).backdropDimAlpha)
        assertEquals(255, base.copy(brightness = 0).backdropDimAlpha)
        assertEquals(0, KeycapStyle.fromState(intArrayOf(0, 100, 0, -1)).brightness)
        assertEquals(150, KeycapStyle.fromState(intArrayOf(0, 100, 0, 151)).brightness)
        assertEquals(150, base.copy(brightness = Int.MAX_VALUE).toState()[3])
        assertEquals(0, base.copy(brightness = Int.MIN_VALUE).toState()[3])
        for (level in 0..150) {
            val draft = base.copy(brightness = level)
            assertEquals(draft, KeycapStyle.fromState(draft.toState()))
            assertEquals(base.primaryColor, draft.primaryColor)
            assertEquals(-2, draft.keyColor(-2, -1))
            assertEquals(-1, draft.readableInk(-1, -2, -2))
            if (level < 100) assertTrue(draft.backdropDimAlpha > draft.copy(brightness = level + 1).backdropDimAlpha)
            if (level > 100) {
                assertTrue(draft.backdropLiftAlpha > draft.copy(brightness = level - 1).backdropLiftAlpha)
                assertEquals(0, draft.backdropDimAlpha)
            } else assertEquals(0, draft.backdropLiftAlpha)
        }
    }

    @Test fun legacyDialogStateIgnoresTheBackgroundSelectorWithoutShiftingMotionFlags() {
        val saved = intArrayOf(15, 70, 80, 40, 4, -17, 1, 1, 0, 1)
        val style = KeycapStyle.fromState(saved)
        assertEquals(KeycapStyle(15, 70, 80, 40, 4, -17, celestialMotion = true, photoMotion = true), style)
        saved[7] = 0
        assertEquals(style, KeycapStyle.fromState(saved))
        assertArrayEquals(saved, style.toState().copyOf(10))
        assertEquals(KeycapStyle(), KeycapStyle.fromState(intArrayOf()))
    }

    @Test fun retiredStyleSlotNeverMovesThePalette() {
        val style = KeycapStyle(tints = listOf(ThemeTint(-1)), primaryColorIndex = 0)
        for (legacyBlur in -2..100) {
            assertEquals(style, KeycapStyle.fromState(style.toState().also { it[10] = legacyBlur }))
        }
    }

    @Test fun independentGlassAndNeutralAnchorsSurviveRotation() {
        val style = KeycapStyle(glass = false, tints = listOf(
            ThemeTint(-1), ThemeTint(-16777216, -100, 100), ThemeTint(-12345), ThemeTint(-23567, 50, -35)
        ))
        assertEquals(style, KeycapStyle.fromState(style.toState()))
        assertEquals(style, KeycapStyle.fromState(style.toState().also { it[10] = 85 }))
        assertEquals(style, KeycapStyle.fromState(style.toState() + intArrayOf(-2, -1, 1)))
        val neutral = KeycapStyle(tints = listOf(ThemeTint(-2)))
        assertEquals(-2, neutral.keyColor(-2, -1))
        assertEquals(-1, neutral.readableInk(-1, -2, -2))
    }

    @Test fun everyOpacityIncludingZeroSurvivesRecreation() {
        for (level in 0..100) {
            val style = KeycapStyle(opacity = level, glass = level % 2 == 0)
            assertEquals(style, KeycapStyle.fromState(style.toState()))
        }
        assertEquals(0, KeycapStyle.fromState(intArrayOf(0, -5)).opacity)
        assertEquals(100, KeycapStyle.fromState(intArrayOf(0, 125)).opacity)
    }

    @Test fun primaryIsAnOptionalTailAfterAllPaletteTriples() {
        for (size in 1..4) {
            val palette = List(size) { ThemeTint(-1 - it) }
            val selected = KeycapStyle(tints = palette, primaryColorIndex = size - 1)
            val saved = selected.toState()
            assertEquals(size - 1, saved.last())
            assertEquals(selected, KeycapStyle.fromState(saved))
            val original = selected.copy(primaryColorIndex = -1)
            assertEquals(original, KeycapStyle.fromState(saved.copyOf(saved.size - 1)))
            saved[saved.lastIndex] = size
            assertEquals(original, KeycapStyle.fromState(saved))
        }
    }
}
