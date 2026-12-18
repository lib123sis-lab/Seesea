// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.graphics.BitmapFactory
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.*
import org.fcitx.fcitx5.android.input.calculator.CalculatorState
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.junit.Assert.*
import org.junit.Test

/** Buildable device tests. A host build does not execute these Android assertions. */
class PenguinThemeInstrumentedTest {
    @Test fun themeSwitchPreservesInkCandidatesAndExpression() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val runtime = Theme.Runtime(PenguinTheme.Light)
            var changes = 0
            val pad = InkPad(context) { changes++ }
            val parent = FrameLayout(context)
            parent.addView(pad)
            parent.layout(0, 0, 400, 800)
            pad.layout(0, 0, 400, 800)
            runtime.bind(pad) { view, palette -> view.applyPalette(palette) }
            for ((action, xy) in listOf(MotionEvent.ACTION_DOWN to (20f to 40f),
                MotionEvent.ACTION_MOVE to (200f to 300f), MotionEvent.ACTION_UP to (380f to 760f))) {
                MotionEvent.obtain(0, 1, action, xy.first, xy.second, 0).also { pad.onTouchEvent(it); it.recycle() }
            }
            val before = pad.snapshot()
            val count = changes
            val candidate = CandidateItemUi(context, runtime)
            candidate.text.text = "木"
            val sameTextView = candidate.text
            val calculator = CalculatorState()
            "12+3×4".forEach { calculator.press(it.toString()) }
            val expression = calculator.expression
            val display = TextView(context).apply { text = expression; runtime.bind(this) { view, palette -> view.setTextColor(palette.keyTextColor) } }
            repeat(20) { runtime.update(if (it % 2 == 0) PenguinTheme.Dark else PenguinTheme.Light) }
            runtime.update(PenguinTheme.Dark)
            val after = pad.snapshot()
            assertEquals(before.size, after.size)
            before.indices.forEach { i ->
                assertEquals(before[i].size, after[i].size)
                before[i].indices.forEach { j -> assertArrayEquals(before[i][j], after[i][j], 0f) }
            }
            assertEquals(count, changes)
            assertEquals(800, pad.height)
            assertSame(sameTextView, candidate.text)
            assertEquals("木", candidate.text.text.toString())
            assertEquals(PenguinTheme.Dark.candidateTextColor, candidate.text.currentTextColor)
            assertEquals(expression, calculator.expression)
            assertEquals(expression, display.text.toString())
            assertEquals(PenguinTheme.Dark.keyTextColor, display.currentTextColor)
        }
    }
    @Test fun originalThemeRestoresKeyAppearanceWithoutChangingKeyIdentity() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val preference = ThemeManager.prefs.keyBorder
            val old = preference.getValue()
            try {
                preference.setValue(false)
                val runtime = Theme.Runtime(PenguinTheme.Light)
                val key = org.fcitx.fcitx5.android.input.keyboard.TextKeyView(
                    instrumentation.targetContext, runtime,
                    org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Text("q", 20f))
                val text = key.mainText
                key.layout(0, 0, 100, 120)
                val appearance = key.getChildAt(0)
                assertNotNull(appearance.background)
                runtime.update(PenguinTheme.Dark)
                assertSame(text, key.mainText)
                assertEquals(PenguinTheme.Dark.keyTextColor, text.currentTextColor)
                runtime.update(ThemePreset.MaterialLight)
                assertFalse(key.bordered)
                assertNull(appearance.background)
                assertEquals(0, appearance.paddingLeft)
                assertEquals(0, appearance.paddingTop)
                assertEquals(100, key.width)
                assertEquals(120, key.height)
            } finally { preference.setValue(old) }
        }
    }
    @Test fun runtimeAssetsAreSmallAndUnattachedAvatarDoesNotSchedule() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            // 图集文件名会随形象迭代变化（blink.png 已被 portrait/sway 取代），
            // 所以遍历目录而不是写死某一个文件；帧高固定 128，宽上限 4096。
            val files = context.assets.list("theme/adelie").orEmpty().filter { it.endsWith(".png") }
            assertTrue("adelie theme must ship at least one png", files.isNotEmpty())
            files.forEach { name ->
                context.assets.open("theme/adelie/$name").use {
                    val bitmap = BitmapFactory.decodeStream(it)
                    assertEquals("$name frame height", 128, bitmap.height)
                    assertTrue("$name width ${bitmap.width}", bitmap.width in 1..4096)
                    assertTrue(bitmap.allocationByteCount <= bitmap.width * bitmap.height * 4)
                    bitmap.recycle()
                }
            }
            assertFalse(PenguinAvatarView(context).animationScheduled)
        }
    }
}
