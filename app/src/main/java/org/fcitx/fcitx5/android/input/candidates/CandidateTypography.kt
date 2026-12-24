// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface
import org.fcitx.fcitx5.android.design.DesignTokens
import splitties.dimensions.dp
import kotlin.math.ceil

/** One font and accessibility-scaled size for typed and handwritten candidates. */
object CandidateTypography {
    const val WORD_INSET_DP = 3
    const val SIZE_SP = DesignTokens.Type.candidateSp

    internal fun sizeSp(widthDp: Int, scale: Float): Float {
        val base = when (widthDp) {
            in 1..319 -> SIZE_SP - 2f
            in 320..359 -> SIZE_SP - 1f
            in 600..Int.MAX_VALUE -> SIZE_SP + 1f
            else -> SIZE_SP
        }
        return base * scale
    }

    private fun sizeSp(context: Context) =
        sizeSp(context.resources.configuration.screenWidthDp, ThemeManager.prefs.textScale)

    fun apply(view: TextView) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp(view.context))
        view.typeface = Typeface.DEFAULT
    }

    /** The live strip, its settings preview and expanded rows share the same face and scale. */
    internal fun applyLabel(view: TextView) {
        apply(view)
        KeyboardTypeface.apply(view)
        view.paint.isFakeBoldText = false
    }

    private fun expandedLabel(context: Context): TextView = TextView(context).also(::applyLabel)

    fun expandedContentHeight(context: Context): Int {
        val sample = expandedLabel(context)
        val metrics = sample.paint.fontMetricsInt
        val lineHeight = ceil(sizeSp(context) * context.resources.displayMetrics.density).toInt()
            .coerceAtLeast(metrics.descent - metrics.ascent)
        return (lineHeight + (metrics.ascent - metrics.top) +
            (metrics.bottom - metrics.descent) + context.dp(4)).coerceAtLeast(context.dp(DesignTokens.Size.touchTarget))
    }
}
