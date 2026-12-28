// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeKeyboardThumbnail
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GradientBackdropTest {
    @Test fun everyPresetSharesOneContinuousDeckAndAConsistentFirstFrame() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(180, 120, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        fun pixels(deck: GradientBackdrop, t: Double): IntArray {
            bitmap.eraseColor(Color.TRANSPARENT)
            deck.setBounds(0, 0, bitmap.width, bitmap.height)
            deck.drawGallery(canvas, t)
            return IntArray(bitmap.width * bitmap.height).also {
                bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            }
        }
        try {
            for (theme in ThemeManager.GradientThemes) {
                val appearance = KeyboardAppearance(theme, KeycapStyle(glass = false), true, 0f)
                assertTrue(theme.name, GlassPolicy.useSharedBackdrop(false, true, Theme.Runtime(theme).separateDeck))
                val reference = appearance.backdrop(context) as GradientBackdrop
                val live = appearance.backdrop(context, allowMotion = true) as GradientBackdrop
                val paused = appearance.copy(style = appearance.style.copy(gradientMotion = false))
                val disabled = paused.backdrop(context, allowMotion = true) as GradientBackdrop
                val still = pixels(reference, 0.0)
                assertArrayEquals(theme.name, still, pixels(disabled, 4.0))
                assertArrayEquals(theme.name, still, pixels(live, 0.0))
                assertArrayEquals(theme.name, still, pixels(reference, 4.0))
                // A long interval or a one-bit pixel delta can pass even when motion is imperceptible.
                val firstSecond = pixels(live, 1.0)
                val visibleChanges = firstSecond.indices.count {
                    val a = still[it]
                    val b = firstSecond[it]
                    maxOf(abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)),
                        abs(Color.blue(a) - Color.blue(b))) >= 15
                }
                assertTrue(theme.name, visibleChanges > still.size / 4)
                val moved = pixels(live, 4.0)
                assertTrue(theme.name, ThemeKeyboardThumbnail.hasGalleryMotion(theme))
                assertNull(theme.name, ThemeKeyboardThumbnail.animatedGalleryAppearance(paused))
                val gallery = requireNotNull(ThemeKeyboardThumbnail.animatedGalleryAppearance(appearance))
                val tile = gallery.backdrop(context, allowMotion = true) as GradientBackdrop
                assertArrayEquals(theme.name, moved, pixels(tile, 4.0))
                assertFalse(paused.style.gradientMotion)
                assertTrue(theme.name, moved.indices.count { moved[it] != still[it] } > moved.size / 10)
                val line = List(bitmap.height) { y -> moved[y * bitmap.width + bitmap.width / 2] }
                assertTrue(theme.name, line.distinct().size > 12)
                assertTrue(theme.name, line.zipWithNext().all { (a, b) ->
                    abs(Color.red(a) - Color.red(b)) < 10 &&
                        abs(Color.green(a) - Color.green(b)) < 10 &&
                        abs(Color.blue(a) - Color.blue(b)) < 10
                })
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun detachedAndReplacedDrawablesStopReceivingFrames() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val image = KeyboardBackdropImage(runner.targetContext)
            val deck = GradientBackdrop(ThemeManager.GradientThemes.first(), allowMotion = true)
            image.sessionActive = true
            image.setImageDrawable(deck)
            assertFalse(deck.isVisible)
            deck.setVisible(true, false)
            image.sessionActive = false
            assertFalse(deck.isVisible)
            deck.setVisible(true, false)
            image.setImageDrawable(ColorDrawable(Color.BLACK))
            assertFalse(deck.isVisible)
        }
    }
}
