// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.status

import android.graphics.Color
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.junit.Assert.*
import org.junit.Test

class ToolbarContrastTest {
    @Test fun separateBarAndDeckInksRemainReadable() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val slider = ToolbarBlurControl(runner.targetContext) {}
            for (theme in ThemeManager.BuiltinThemes) {
                slider.tint(theme)
                val expected = (slider.getChildAt(0) as TextView).currentTextColor
                if (theme.candidateTextColor == Color.WHITE) assertEquals(Color.WHITE, expected)
                else assertTrue(theme.name, ColorUtils.calculateContrast(expected, theme.barColor or Color.BLACK) >= 4.5)
                for (i in 0 until slider.childCount) {
                    when (val part = slider.getChildAt(i)) {
                        is TextView -> {
                            assertEquals(expected, part.currentTextColor)
                            assertEquals(1f, part.alpha, 0f)
                        }
                        is SeekBar -> assertEquals(expected, part.thumbTintList?.defaultColor)
                    }
                }
                val ink = theme.keyTextColor
                val veil = if (ColorUtils.calculateLuminance(ink) > .179) Color.BLACK else Color.WHITE
                val overlay = ColorUtils.setAlphaComponent(veil, ToolbarBackdrop.coverageFor(ink, veil))
                for (base in listOf(Color.BLACK, Color.WHITE)) {
                    val surface = ColorUtils.compositeColors(overlay, base)
                    assertTrue(theme.name, ColorUtils.calculateContrast(ink, surface) >= 4.5)
                }
            }
        }
    }
}
