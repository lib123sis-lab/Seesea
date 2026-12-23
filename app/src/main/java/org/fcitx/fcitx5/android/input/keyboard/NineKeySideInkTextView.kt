/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.widget.TextView

/**
 * Centers the *ink* of a glyph instead of its font box. Full-width Chinese punctuation is
 * off-centre inside its em box — 「，」 hugs the left edge and 「。」 sits low — so TextView's
 * gravity leaves the dots on visibly different columns and the whole run drifts right.
 *
 * The text is drawn directly so the glyph origin is known. [Paint.getTextBounds] reports the
 * ink box relative to (0, baseline), which gives the two offsets:
 * - baseline = contentCenterY - (bounds.top + bounds.bottom) / 2
 * - x = contentCenterX - (bounds.left + bounds.right) / 2
 * Both are measured with the view's own paint, so text size, typeface and a theme font are
 * honoured without hard-coded glyph metrics. Padding is removed from the content area first.
 */
internal class InkCenteredTextView(context: Context) : TextView(context) {
    private val bounds = Rect()

    /**
     * Gboard 参考布局的九键左符号栏是**左对齐**窄带：true 时字形墨迹贴着左侧 padding 起排，
     * 而不是在可见宽度里居中。竖直方向仍然按墨迹居中。
     */
    var alignLeft: Boolean = false

    override fun onDraw(canvas: Canvas) {
        val value = text
        if (value.isNullOrEmpty()) {
            super.onDraw(canvas)
            return
        }
        val glyphs = value.toString()
        paint.getTextBounds(glyphs, 0, glyphs.length, bounds)
        if (bounds.isEmpty) {
            super.onDraw(canvas)
            return
        }

        val contentLeft = paddingLeft.toFloat()
        val contentRight = (width - paddingRight).toFloat()
        val contentTop = paddingTop.toFloat()
        val contentBottom = (height - paddingBottom).toFloat()
        val centerX = (contentLeft + contentRight) / 2f
        val centerY = (contentTop + contentBottom) / 2f

        // FontMetrics place the line box, then the ink bounds correct the glyph offset inside
        // it; the two steps land the ink centre exactly on the content centre.
        val metrics = paint.fontMetrics
        val lineBaseline = centerY - (metrics.ascent + metrics.descent) / 2f
        val inkCenterY = lineBaseline + (bounds.top + bounds.bottom) / 2f
        val baseline = lineBaseline + (centerY - inkCenterY)
        val x = centerX - (bounds.left + bounds.right) / 2f

        val align = paint.textAlign
        // Direct drawing bypasses TextView.onDraw, including its stateful text color.
        paint.color = currentTextColor
        paint.textAlign = Paint.Align.LEFT
        val drawX = if (alignLeft) contentLeft - bounds.left else x
        canvas.drawText(glyphs, drawX, baseline, paint)
        paint.textAlign = align
    }
}
