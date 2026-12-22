// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin

/** Reserve both baselines even for rare glyphs and symbols without a reading. */
internal fun handwritingLabel(text: String, source: String = text): CharSequence {
    val reading = HandwritingPinyin.annotate(source)
        ?: (if (source != text) HandwritingPinyin.annotate(text) else null)
        ?: "\u00a0"
    return SpannableStringBuilder(reading).append('\n').append(text).apply {
        setSpan(RelativeSizeSpan(0.55f), 0, reading.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** Measure both baselines against the actual strip, including fallback Chinese metrics. */
internal fun android.widget.TextView.fitHandwritingLabel() {
    org.fcitx.fcitx5.android.input.candidates.CandidateTypography.apply(this)
    val preferred = textSize
    fun fit(height: Int) {
        val room = height - compoundPaddingTop - compoundPaddingBottom
        if (room <= 0) return
        val measured = android.text.TextPaint(paint).apply { textSize = preferred }
        val probe = android.text.StaticLayout.Builder.obtain(text, 0, text.length, measured, 100000)
            .setIncludePad(false).build()
        val target = preferred * minOf(1f, room * .93f / probe.height.coerceAtLeast(1))
        if (kotlin.math.abs(target - textSize) > .5f)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, target)
    }
    addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ -> fit(bottom - top) }
    fit(height)
}
