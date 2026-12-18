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

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val value = text.toString()
        if (value == lastValue && lastHeight == heightMeasureSpec &&
            lastSize == textSize && lastFace === typeface) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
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
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
