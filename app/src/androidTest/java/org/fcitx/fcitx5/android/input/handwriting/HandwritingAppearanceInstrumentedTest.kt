// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CandidatePinyin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import splitties.dimensions.dp

class HandwritingAppearanceInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun handwritingAndTypingUseTheSameSingleLineWithOptionalReadings() {
        val preference = AppPrefs.getInstance().keyboard.candidatePinyin
        val previous = preference.getValue()
        try {
            instrumentation.runOnMainSync {
                preference.setValue(true)
                CandidatePinyin.prepare()
            }
            val deadline = SystemClock.uptimeMillis() + 10000L
            var ready = false
            while (!ready && SystemClock.uptimeMillis() < deadline) {
                instrumentation.runOnMainSync { ready = CandidatePinyin.visible() }
                if (!ready) SystemClock.sleep(25)
            }
            assertTrue(ready)
            instrumentation.runOnMainSync {
                val theme = ThemeManager.activeTheme
                val typed = CandidateItemUi(context, theme).text
                val handwriting = handwritingCandidate(context, theme)
                val height = View.MeasureSpec.makeMeasureSpec(context.dp(48), View.MeasureSpec.EXACTLY)
                fun render(label: TextView): Bitmap {
                    label.text = "你好"
                    label.measure(View.MeasureSpec.makeMeasureSpec(context.dp(180), View.MeasureSpec.EXACTLY), height)
                    label.layout(0, 0, label.measuredWidth, label.measuredHeight)
                    assertEquals("你好", label.text.toString())
                    assertEquals(1, label.lineCount)
                    return Bitmap.createBitmap(label.width, label.height, Bitmap.Config.ARGB_8888)
                        .also { label.draw(Canvas(it)) }
                }
                assertEquals(typed.currentTextColor, handwriting.currentTextColor)
                assertEquals(typed.textSize, handwriting.textSize, 0f)
                val annotated = render(handwriting)
                assertTrue(annotated.sameAs(render(typed)))
                preference.setValue(false)
                val plain = render(handwritingCandidate(context, theme))
                assertTrue(plain.sameAs(render(CandidateItemUi(context, theme).text)))
                assertFalse(annotated.sameAs(plain))
                val natural = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                handwriting.text = "你"
                handwriting.measure(natural, height)
                val narrow = handwriting.measuredWidth
                handwriting.text = "你今天好吗"
                handwriting.measure(natural, height)
                assertTrue(handwriting.measuredWidth > narrow)
            }
        } finally {
            instrumentation.runOnMainSync { preference.setValue(previous) }
        }
    }

    @Test fun customFontColorRepaintsExistingInkAndCandidateOnBothPalettes() {
        instrumentation.runOnMainSync {
            val color = ThemeManager.prefs.keyboardFontColor
            val previous = color.getValue()
            try {
                val palette = Theme.Runtime(PenguinTheme.Light)
                val label = handwritingCandidate(context, palette)
                val pad = InkPad(context, strokeFeedback = {}) {}
                pad.layout(0, 0, 160, 80)
                palette.bind(pad) { view, theme -> view.applyPalette(theme, sharedSurface = true) }
                for ((action, x) in listOf(MotionEvent.ACTION_DOWN to 10f, MotionEvent.ACTION_UP to 150f)) {
                    val event = MotionEvent.obtain(0, 1, action, x, 40f, 0)
                    pad.onTouchEvent(event)
                    event.recycle()
                }
                val ink = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888)
                for ((theme, chosen) in listOf(PenguinTheme.Dark to Color.BLACK, PenguinTheme.Light to Color.WHITE)) {
                    color.setValue(chosen)
                    palette.update(theme)
                    ink.eraseColor(Color.TRANSPARENT)
                    pad.draw(Canvas(ink))
                    assertEquals(chosen, ink.getPixel(80, 40))
                    assertEquals(chosen, label.currentTextColor)
                    assertEquals(1, pad.snapshot().size)
                }
            } finally {
                color.setValue(previous)
            }
        }
    }
}
