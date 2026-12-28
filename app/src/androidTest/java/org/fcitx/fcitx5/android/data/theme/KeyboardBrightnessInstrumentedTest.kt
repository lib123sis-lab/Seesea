// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardBrightnessInstrumentedTest {
    @Test fun movingBrightnessWithClearKeysNeverPassesTranslucencyToContrast() {
        for (level in 0..KeycapStyle.MAX_BRIGHTNESS) {
            for (opacity in listOf(0, 1, 47, 100)) {
                val style = KeycapStyle(glass = false, opacity = opacity, brightness = level)
                for (key in listOf(Color.TRANSPARENT, 0x66776655, Color.WHITE)) {
                    val deck = 0xff52667a.toInt()
                    val background = style.visibleSurface(key, deck, dimDeck = true)
                    val ink = style.readableInk(Color.BLACK, key, deck, dimDeck = true)
                    assertEquals(255, Color.alpha(background))
                    if (level != 100) assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(ink, background) >= 4.5)
                }
            }
        }
    }

    @Test fun builtInAndPhotoBackgroundsAreDimmedOnceInPreviewAndInput() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val context = runner.targetContext
            val deck = ThemePreset.MaterialLight
            val photo = deck.deriveCustomBackground("test", "unused", "unused", brightness = 80)
            val size = View.MeasureSpec.makeMeasureSpec(16, View.MeasureSpec.EXACTLY)
            val output = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val white = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            for (preview in listOf(true, false)) {
                val host = KeyboardBackdropView(context, preview)
                fun sample(theme: Theme, level: Int): Int {
                    val palette = if (preview) theme else Theme.Runtime(theme)
                    val style = KeycapStyle(brightness = level, glass = false)
                    val source = if (theme is Theme.Custom) BitmapDrawable(context.resources, white) else null
                    host.imageDrawable = palette.keyboardBackdrop(context, false, style, source)
                    host.applyGlassOverlay(palette, style)
                    host.measure(size, size)
                    host.layout(0, 0, 16, 16)
                    output.eraseColor(Color.TRANSPARENT)
                    host.draw(Canvas(output))
                    return output.getPixel(8, 8)
                }
                assertEquals(deck.keyboardColor, sample(deck, 100))
                assertEquals(Color.BLACK, sample(deck, 0))
                assertEquals(Color.BLACK, sample(photo, 0))
                assertTrue(Color.red(sample(deck, 50)) in 116..120)
                assertEquals(deck.keyboardColor, sample(deck, 100))
                // A legacy photo with 80% original brightness should show 40% at half brightness.
                assertTrue(Color.red(sample(photo, 50)) in 101..103)
                assertTrue(Color.red(sample(photo, 100)) in 203..205)
                assertTrue(Color.red(sample(photo, 150)) in 220..222)
                assertTrue(Color.red(sample(deck, 150)) > Color.red(deck.keyboardColor))
                assertTrue(Color.red(sample(deck, 50)) in 116..120)
            }
        }
    }
}
