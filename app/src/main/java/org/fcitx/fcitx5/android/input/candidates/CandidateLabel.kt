// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.Typeface
import android.widget.TextView

/** Fit the actual label inside its row, even for fonts with extreme vertical metrics. */
@SuppressLint("AppCompatCustomView")
internal class CandidateLabel(context: Context) : TextView(context) {
    private val bounds = Rect()
    private var original: Typeface? = null
    private var fallback = false
    private var lastValue: String? = null
    private var lastHeight = 0
    private var lastSize = 0f
    private var lastFace: Typeface? = null

    init { includeFontPadding = false }

    // Flexbox may remeasure a recycled chip at the previous word's width.
    // Reserve enough width for a short label even when fallback glyphs differ.
    private fun measureLabel(widthSpec: Int, heightSpec: Int, value: String) {
        val available = MeasureSpec.getSize(widthSpec) - compoundPaddingLeft - compoundPaddingRight
        val natural = if (available > 0 && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED &&
            value.length in 1..4 && value.all { it in '㐀'..'鿿' })
            paint.measureText(value) / textScaleX.coerceAtLeast(.01f) else 0f
        val fit = if (natural > available && available > 1) ((available - 1) / natural).coerceIn(.5f, 1f) else 1f
        if (textScaleX != fit) textScaleX = fit
        super.onMeasure(widthSpec, heightSpec)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val value = text.toString()
        if (value == lastValue && lastHeight == heightMeasureSpec &&
            lastSize == textSize && lastFace === typeface) {
            measureLabel(widthMeasureSpec, heightMeasureSpec, value)
            return
        }
        if (fallback && typeface === lastFace) {
            typeface = original
        }
        fallback = false
        val face = typeface
        if (face != null && face != Typeface.DEFAULT && value.isNotBlank()) {
            paint.getTextBounds(value, 0, value.length, bounds)
            val limit = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
            val metrics = paint.fontMetricsInt
            if (bounds.isEmpty || paint.measureText(value) <= 0f ||
                (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED && limit > 0 &&
                    metrics.descent - metrics.ascent > limit &&
                    (bounds.height() > limit || -bounds.top > (limit - metrics.ascent - metrics.descent) / 2 ||
                        bounds.bottom > (limit + metrics.ascent + metrics.descent) / 2))) {
                original = face
                typeface = Typeface.defaultFromStyle(face.style)
                fallback = true
            }
        }
        lastValue = value
        lastHeight = heightMeasureSpec
        lastSize = textSize
        lastFace = typeface
        measureLabel(widthMeasureSpec, heightMeasureSpec, value)
    }
}
