package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class CharacterPaletteSeparationTest {
    private fun luminosity(color: Int): Double {
        fun channel(shift: Int): Double {
            val v = ((color ushr shift) and 0xff) / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return channel(16) * 0.2126 + channel(8) * 0.7152 + channel(0) * 0.0722
    }

    private fun ratio(a: Int, b: Int): Double {
        val light = maxOf(luminosity(a), luminosity(b))
        val dark = minOf(luminosity(a), luminosity(b))
        return (light + 0.05) / (dark + 0.05)
    }

    @Test fun lightAndDarkPenguinHaveDistinctColorsAndReadableText() {
        for ((night, penguin) in listOf(
            PenguinTheme.Dark to PenguinTheme.Light
        )) {
            assertNotEquals(night.backgroundColor, penguin.backgroundColor)
            assertNotEquals(night.accentKeyBackgroundColor, penguin.accentKeyBackgroundColor)
            for (theme in listOf(night, penguin)) {
                assertTrue(ratio(theme.keyTextColor, theme.keyBackgroundColor) >= 4.5)
                assertTrue(ratio(theme.candidateTextColor, theme.barColor) >= 4.5)
                assertTrue(ratio(theme.accentKeyTextColor, theme.accentKeyBackgroundColor) >= 4.5)
            }
        }
    }
}
