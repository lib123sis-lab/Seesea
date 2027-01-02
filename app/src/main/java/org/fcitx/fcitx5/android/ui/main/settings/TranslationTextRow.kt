// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.NoCopySpan
import android.text.Spannable
import android.text.Spanned
import android.text.StaticLayout
import android.text.style.LeadingMarginSpan
import android.text.style.ReplacementSpan
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.text.BreakIterator
import kotlin.math.ceil

/** Keep the actual editor and selection in one buffer. Only the first two lines
 * share space with the end-aligned actions. No soft breaks enter the user text. */
class TranslationTextRow(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val field get() = getChildAt(0) as TextView

    override fun onFinishInflate() {
        super.onFinishInflate()
        // Even with a small system font the third line starts below the 48dp actions.
        val minLine = ceil(25 * resources.displayMetrics.density).toInt()
        if (field.lineHeight < minLine) field.setLineSpacing((minLine - field.lineHeight).toFloat(), 1f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val actions = getChildAt(1)
        val value = field.text as? Spannable
        if (value != null && field.visibility != View.GONE) {
            val reserved = if (actions.visibility == View.GONE) 0 else {
                measureChildWithMargins(actions, widthMeasureSpec, 0, heightMeasureSpec, 0)
                actions.measuredWidth + ceil(4 * resources.displayMetrics.density).toInt()
            }
            val width = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight -
                field.compoundPaddingLeft - field.compoundPaddingRight
            wrap(value, width, reserved)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun wrap(text: Spannable, width: Int, reserved: Int) {
        val old = text.getSpans(0, text.length, Obstacle::class.java).toMutableList()
        fun place(start: Int, end: Int, span: Obstacle) {
            // Do not invalidate DynamicLayout repeatedly on cursor/selection changes.
            val existing = old.indexOfFirst {
                it == span && text.getSpanStart(it) == start && text.getSpanEnd(it) == end
            }
            if (existing >= 0) old.removeAt(existing)
            else text.setSpan(span, start, end, if (span is Head) Spanned.SPAN_PARAGRAPH else Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (reserved in 1 until width && text.isNotEmpty()) {
            val plain = text.toString()
            val narrow = StaticLayout.Builder.obtain(plain, 0, plain.length, field.paint, width - reserved)
                .setBreakStrategy(field.breakStrategy).setHyphenationFrequency(field.hyphenationFrequency)
                .setMaxLines(3).build()
            val boundaries by lazy { BreakIterator.getCharacterInstance().apply { setText(plain) } }
            for (line in 0 until minOf(2, narrow.lineCount)) {
                val start = narrow.getLineStart(line)
                val end = narrow.getLineEnd(line)
                if (end <= start) continue
                val rtl = narrow.getParagraphDirection(line) < 0
                if (rtl == (layoutDirection != View.LAYOUT_DIRECTION_RTL)) {
                    // When the controls are on the leading edge, indent the paragraph natively.
                    if (start == 0 || plain[start - 1] == '\n') {
                        val stop = plain.indexOf('\n', start).let { if (it == -1) plain.length else it + 1 }
                        place(start, stop, Head(reserved, 2 - line))
                    }
                } else if (end < plain.length && plain[end - 1] != '\n') {
                    val last = boundaries.preceding(end)
                    if (last >= start) place(last, end, Tail(reserved))
                }
            }
        }
        old.forEach { text.removeSpan(it) }
    }

    private interface Obstacle : NoCopySpan, android.text.style.UpdateLayout
    private data class Head(val width: Int, val lines: Int) :
        LeadingMarginSpan.Standard(width, 0), LeadingMarginSpan.LeadingMarginSpan2, Obstacle {
        override fun getLeadingMarginLineCount() = lines
    }

    // Android only has a leading margin span. For trailing controls add the
    // reserved advance to the final grapheme, leaving its drawing unchanged.
    private data class Tail(val extra: Int) : ReplacementSpan(), Obstacle {
        override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?) =
            paint.measureText(text, start, end).toInt() + extra

        override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float,
                          top: Int, y: Int, bottom: Int, paint: Paint) {
            canvas.drawText(text, start, end, x, y.toFloat(), paint)
        }
    }
}
