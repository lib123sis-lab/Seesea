// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.barInk
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.input.bar.ui.CandidateUi
import org.fcitx.fcitx5.android.input.candidates.CandidateLabel
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import org.fcitx.fcitx5.android.input.candidates.horizontal.CandidateChipBudget
import splitties.dimensions.dp

internal fun candidatePreviewRow(context: Context, theme: Theme, examples: List<String>): LinearLayout {
    val stripHeight = context.dp(DesignTokens.Size.touchTarget)
    val startSlot = context.dp(CandidateUi.TOOLBAR_DP)
    val endSlot = context.dp(CandidateUi.EXPAND_DP)
    fun icon(resource: Int) = ImageView(context).apply {
        setImageResource(resource)
        setColorFilter(theme.barInk)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
    }
    val row = object : LinearLayout(context) {
        private var count = -1
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = View.MeasureSpec.getSize(widthMeasureSpec) - startSlot - endSlot
            val size = CandidateChipBudget.visibleCount(width, resources.displayMetrics.density,
                examples.firstOrNull().orEmpty(), examples.size)
            if (width <= 0 && count != 0) {
                count = 0
                removeAllViews()
            } else if (width > 0 && size != count) {
                count = size
                removeAllViews()
                addView(icon(R.drawable.ic_seesea_more_vert), startSlot, stripHeight)
                repeat(size) { index ->
                    if (index > 0) addView(View(context).apply {
                        setBackgroundColor(androidx.core.graphics.ColorUtils.setAlphaComponent(theme.barInk, 31))
                    }, LayoutParams(context.dp(1), (stripHeight * .44f).toInt()).apply { gravity = Gravity.CENTER_VERTICAL })
                    addView(CandidateLabel(context).apply {
                        setTag(R.id.library_sample, true)
                        text = examples[index]
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        setHorizontallyScrolling(false)
                        gravity = Gravity.CENTER
                        CandidateTypography.applyLabel(this)
                        applyCandidateInk(theme)
                    }, LayoutParams(0, stripHeight, 1f))
                }
                addView(icon(R.drawable.ic_baseline_expand_more_24), endSlot, stripHeight)
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
    return row
}
