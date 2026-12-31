// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.children
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.candidates.CandidateLabel
import org.junit.Assert.*
import org.junit.Test
import splitties.dimensions.dp

class CandidatePreviewFitTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()

    @Test fun narrowLargeTypeCellsPreserveTheirFirstVisibleGlyphAndIdentity() = runner.runOnMainSync {
        val context = runner.targetContext
        val label = CandidateLabel(context).apply {
            layoutParams = FrameLayout.LayoutParams(24, 56)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 40f)
            isSingleLine = true
            setHorizontallyScrolling(false)
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }
        fun pixels(value: String): IntArray {
            label.text = value
            label.measure(View.MeasureSpec.makeMeasureSpec(24, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(56, View.MeasureSpec.EXACTLY))
            label.layout(0, 0, 24, 56)
            val bitmap = Bitmap.createBitmap(24, 56, Bitmap.Config.ARGB_8888)
            label.draw(Canvas(bitmap))
            assertEquals(value, label.text.toString())
            val pixels = IntArray(24 * 56)
            bitmap.getPixels(pixels, 0, 24, 0, 0, 24, 56)
            bitmap.recycle()
            assertTrue(value, pixels.any { Color.alpha(it) > 0 })
            return pixels
        }
        val first = pixels("春天出发去旅行")
        val second = pixels("秋天出发去旅行")
        assertFalse(first.contentEquals(second))
        for (sample in listOf("，", "四季", "𠮷", "👨‍👩‍👧")) pixels(sample)
    }

    @Test fun narrowingThePreviewClearsStaleLabelsAndWideningRestoresThem() = runner.runOnMainSync {
        val context = runner.targetContext
        val words = listOf("，", "出发", "山间风景很好看", "🙂")
        val row = candidatePreviewRow(context, ThemeManager.activeTheme, words)
        fun labels(dp: Int): List<String> {
            row.measure(View.MeasureSpec.makeMeasureSpec(context.dp(dp), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(context.dp(48), View.MeasureSpec.EXACTLY))
            return row.children.filterIsInstance<CandidateLabel>().map {
                assertEquals(TextUtils.TruncateAt.END, it.ellipsize)
                it.text.toString()
            }.toList()
        }
        assertEquals(words, labels(350))
        assertTrue(labels(24).isEmpty())
        assertEquals(words, labels(350))
    }
}
