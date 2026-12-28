// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.status

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.barInk
import org.junit.Assert.*
import org.junit.Test

class ToolbarContrastTest {
    @Test fun separateBarAndDeckInksRemainReadable() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            assertNull(StatusAreaWindow().onCreateBarExtension())
            for (theme in ThemeManager.BuiltinThemes) {
                val expected = theme.barInk
                if (theme.candidateTextColor == Color.WHITE) assertEquals(Color.WHITE, expected)
                else assertTrue(theme.name, ColorUtils.calculateContrast(expected, theme.barColor or Color.BLACK) >= 4.5)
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
