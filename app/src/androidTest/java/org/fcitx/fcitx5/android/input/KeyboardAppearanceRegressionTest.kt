// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.fcitx.fcitx5.android.input.candidates.CandidateLabel
import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface
import org.junit.Assert.*
import org.junit.Test

class KeyboardAppearanceRegressionTest {
    private val runner = InstrumentationRegistry.getInstrumentation()

    @Test fun scriptUsesStatusAndKeepsRawLetters() {
        val ctx = runner.targetContext
        fun toggle(state: String) = NineKeyScript.update(arrayOf(
            Action(1, false, false, false, "chttrans", "fcitx-chttrans-" + state, "", "", null)
        ))
        try {
            toggle("active")
            assertEquals("中國123abc", NineKeyScript.output(ctx, "中国123abc"))
            assertTrue(NineKeyScript.isTraditional)
            assertEquals("中國輸入法", NineKeyScript.candidate(ctx, "中国输入法", -115_000))
            assertEquals("→學習漢字", NineKeyScript.candidate(ctx, "→学习汉字", -100_001))
            assertEquals("中国输入法", NineKeyScript.candidate(ctx, "中国输入法", -100_001, verbatim = true))
            assertFalse(NineKeyScript.update(emptyArray()))
            assertTrue(NineKeyScript.isTraditional)
        } finally {
            toggle("inactive")
        }
        assertEquals("中国", NineKeyScript.output(ctx, "中国"))
        assertEquals("学习汉字", NineKeyScript.candidate(ctx, "学习汉字", -104_000))
    }

    @Test fun glyphsRemainVisibleAfterFaceAndSizeChanges() = runner.runOnMainSync {
        val ctx = runner.targetContext
        val key = AutoScaleTextView(ctx).apply {
            text = "w"
            scaleMode = AutoScaleTextView.Mode.Proportional
            setTextColor(Color.WHITE)
        }
        val word = CandidateLabel(ctx).apply {
            layoutParams = android.widget.FrameLayout.LayoutParams(290, 82)
            isSingleLine = true
            setHorizontallyScrolling(false)
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = android.view.Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        fun verify(view: View, width: Int, height: Int, minimum: Int) {
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val rows = (0 until height).count { y ->
                (0 until width).any { x -> Color.alpha(bitmap.getPixel(x, y)) > 100 }
            }
            bitmap.recycle()
            assertTrue("sample=" + (view as android.widget.TextView).text + " size=" + view.textSize + " baseline=" + view.baseline + " scroll=" + view.scrollX + "," + view.scrollY + " layout=" + view.layout?.width + " line=" + view.layout?.getLineLeft(0) + " visible rows = " + rows, rows >= minimum)
        }
        for (family in KeyboardFontFamily.values().filter { it != KeyboardFontFamily.Imported }) {
            KeyboardTypeface.apply(key, family)
            KeyboardTypeface.apply(word, family)
            for (px in listOf(42f, 54f, 61f)) {
                key.setTextSize(0, px)
                word.setTextSize(0, px)
                verify(key, 96, 68, 14)
                for (sample in listOf("好", "中國", "微信支付", "🙂")) {
                    word.text = sample
                    verify(word, 290, 82, 15)
                }
            }
        }
    }
}
