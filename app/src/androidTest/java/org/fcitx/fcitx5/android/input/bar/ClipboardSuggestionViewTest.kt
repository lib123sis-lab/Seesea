// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.fcitx.fcitx5.android.input.bar.ui.idle.ClipboardSuggestionUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the real suggestion view with in-memory content, without a clipboard or IME. */
class ClipboardSuggestionViewTest {
    @Test fun syntheticSuggestionRendersAndRoutesClickThenClears() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ui = ClipboardSuggestionUi(instrumentation.targetContext, PenguinTheme.Light)
            val sample = "synthetic sample text"
            var clicks = 0
            var longClicks = 0
            ui.bindSuggestionActions(
                onClick = { clicks++; ui.clearSuggestion() },
                onLongClick = { longClicks++ },
            )
            ui.showSuggestion("验证码 123456", masked = true)
            assertEquals("••••••", ui.text.text.toString())
            assertEquals("••••••", ui.text.contentDescription.toString())
            assertEquals(View.VISIBLE, ui.fillCodeButton.visibility)
            ui.showSuggestion(sample)
            assertEquals("synthetic s…", ui.text.text.toString())
            assertEquals(sample, ui.text.contentDescription.toString())
            assertEquals(View.VISIBLE, ui.sendCodeButton.visibility)
            assertNull(ui.codeToSend)
            ui.root.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(80, View.MeasureSpec.EXACTLY),
            )
            ui.root.layout(0, 0, 400, 80)
            val frame = Bitmap.createBitmap(400, 80, Bitmap.Config.ARGB_8888)
            try {
                ui.root.draw(Canvas(frame))
            } finally {
                frame.recycle()
            }
            assertTrue(ui.suggestionView.performLongClick())
            assertEquals(1, longClicks)
            assertTrue(ui.suggestionView.performClick())
            assertEquals(1, clicks)
            assertEquals("", ui.text.text.toString())
            assertNull(ui.text.contentDescription)
            assertEquals(View.GONE, ui.sendCodeButton.visibility)
        }
    }

    @Test fun replacementAndClearUpdateCodeAndAccessibility() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ui = ClipboardSuggestionUi(instrumentation.targetContext, PenguinTheme.Light)
            ui.showSuggestion("123456")
            assertEquals("123456", ui.codeToSend)
            assertEquals("123456", ui.text.contentDescription.toString())
            ui.showSuggestion("synthetic replacement")
            assertNull(ui.codeToSend)
            assertEquals("synthetic replacement", ui.text.contentDescription.toString())
            ui.clearSuggestion()
            assertEquals(View.GONE, ui.sendCodeButton.visibility)
            assertNull(ui.text.contentDescription)
        }
    }

    @Test fun explicitLocalFillRemainsSeparateAndReachableOnNarrowBar() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val ui = ClipboardSuggestionUi(context, PenguinTheme.Light)
            var pastes = 0
            var fills = 0
            var sends = 0
            ui.bindSuggestionActions(onClick = { pastes++ }, onLongClick = {})
            ui.fillCodeButton.setOnClickListener { fills++ }
            ui.sendCodeButton.setOnClickListener { sends++ }
            ui.showSuggestion("验证码：012345")
            assertEquals(View.VISIBLE, ui.fillCodeButton.visibility)
            assertEquals(context.getString(org.fcitx.fcitx5.android.R.string.i18n_m2_bar_fill_code_desc),
                ui.fillCodeButton.contentDescription.toString())
            assertEquals(context.getString(org.fcitx.fcitx5.android.R.string.i18n_m2_bar_send_clipboard_desc),
                ui.sendCodeButton.contentDescription.toString())
            val dp = context.resources.displayMetrics.density
            val width = (180 * dp).toInt()
            val height = (48 * dp).toInt()
            ui.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            ui.root.layout(0, 0, width, height)
            assertTrue(ui.suggestionView.width > 0)
            assertTrue(ui.fillCodeButton.width >= height && ui.sendCodeButton.width >= height)
            assertTrue(ui.suggestionView.right <= ui.fillCodeButton.left)
            assertTrue(ui.fillCodeButton.right <= ui.sendCodeButton.left && ui.sendCodeButton.right <= width)
            assertTrue(ui.fillCodeButton.performClick())
            assertEquals(1, fills)
            assertEquals(0, pastes)
            assertEquals(0, sends)
            assertTrue(ui.suggestionView.performClick())
            assertTrue(ui.sendCodeButton.performClick())
            assertEquals(1, pastes)
            assertEquals(1, sends)
            ui.showSuggestion("123456")
            assertEquals(View.GONE, ui.fillCodeButton.visibility)
            assertEquals(View.VISIBLE, ui.sendCodeButton.visibility)
            ui.showSuggestion("验证码 1234；验证码 5678")
            assertEquals(View.GONE, ui.fillCodeButton.visibility)
            ui.clearSuggestion()
            assertEquals(View.GONE, ui.fillCodeButton.visibility)
        }
    }
}
