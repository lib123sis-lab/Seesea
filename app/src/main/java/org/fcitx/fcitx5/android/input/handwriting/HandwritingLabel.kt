// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import androidx.core.widget.doAfterTextChanged
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin

/** Reserve both baselines even for rare glyphs and symbols without a reading. */
internal fun handwritingLabel(text: String, source: String = text): CharSequence {
    fun readingOf(word: String) = if (word.codePointCount(0, word.length) > 1)
        HandwritingPinyin.of(word) ?: HandwritingPinyin.annotate(word)
    else HandwritingPinyin.annotate(word)
    val reading = readingOf(source)
        ?: (if (source != text) readingOf(text) else null)
        ?: "\u00a0"
    return SpannableStringBuilder(reading).append('\n').append(text).apply {
        setSpan(RelativeSizeSpan(0.55f), 0, reading.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

// MaterialButton can be remeasured at its original minimum after a model update.
// Use the actual strings, not a cached layout or an already clipped line.
internal fun android.widget.TextView.handwritingWidthPx(): Int {
    val label = text.toString()
    val density = resources.displayMetrics.density
    val glyphs = label.substringAfterLast('\n')
    val reading = label.substringBefore('\n', "")
    val glyphWidth = maxOf(paint.measureText(glyphs), glyphs.codePointCount(0, glyphs.length) * textSize)
    val glyphCount = glyphs.codePointCount(0, glyphs.length)
    val content = maxOf(glyphWidth, paint.measureText(reading) * .56f, glyphCount * 22f * density)
    return maxOf((48f * density).toInt(), kotlin.math.ceil(content + 5f * density).toInt() +
        compoundPaddingLeft + compoundPaddingRight)
}

/** Measure both baselines against the actual strip, including fallback Chinese metrics. */
internal fun android.widget.TextView.fitHandwritingLabel() {
    org.fcitx.fcitx5.android.input.candidates.CandidateTypography.apply(this)
    org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface.apply(this)
    ellipsize = null
    isSingleLine = false
    maxLines = 2
    setLineSpacing(0f, 1f)
    if (android.os.Build.VERSION.SDK_INT >= 28) isFallbackLineSpacing = true
    val preferred = textSize
    maxWidth = Int.MAX_VALUE
    setHorizontallyScrolling(true)
    var fittedHeight = -1
    var fittedWidth = -1
    fun reserveWidth() {
        val target = handwritingWidthPx()
        if (minWidth != target || maxWidth != target) setWidth(target)
        if (minimumWidth != target) minimumWidth = target
        layoutParams?.let { params ->
            if (params.width != target) {
                params.width = target
                layoutParams = params
                // Width can change from a layout callback when the final result replaces
                // the fast pass. Request a new traversal outside the current traversal.
                post {
                    if (isAttachedToWindow && width != handwritingWidthPx()) {
                        forceLayout()
                        (parent as? android.view.View)?.requestLayout()
                    }
                }
            }
        }
    }
    fun fit(height: Int) {
        val room = height - compoundPaddingTop - compoundPaddingBottom
        if (room <= 0 || (fittedHeight == room && fittedWidth == width)) return
        fittedHeight = room
        fittedWidth = width
        val measured = android.text.TextPaint(paint).apply { textSize = preferred }
        val probe = android.text.StaticLayout.Builder.obtain(text, 0, text.length, measured, 100000)
            .setIncludePad(false).apply {
                if (android.os.Build.VERSION.SDK_INT >= 28) setUseLineSpacingFromFallbacks(true)
            }.build()
        val target = preferred * minOf(1f, room * .93f / probe.height.coerceAtLeast(1))
        if (kotlin.math.abs(target - textSize) > .5f)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, target)
        reserveWidth()
    }
    addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ -> fit(bottom - top) }
    doAfterTextChanged {
        fittedHeight = -1
        if (height > compoundPaddingTop + compoundPaddingBottom) fit(height) else reserveWidth()
    }
    reserveWidth()
    fit(height)
}
