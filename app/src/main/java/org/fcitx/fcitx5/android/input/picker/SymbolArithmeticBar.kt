/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.data.picker.PickerData
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedOffer
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedSuggestions
import org.fcitx.fcitx5.android.utils.localizedResources
import org.fcitx.fcitx5.android.utils.rippleDrawable
import splitties.dimensions.dp
import kotlin.math.ceil

/** Symbol-only title extension: scrollable categories and the current one-shot result. */
internal class SymbolArithmeticBar(
    context: Context,
    theme: Theme,
    tabs: PickerTabsUi,
    categories: List<PickerData.Category>,
    private val currentOffer: () -> ArithmeticCommittedOffer.Offer?,
    private val commitOffer: (ArithmeticCommittedOffer.Offer) -> Boolean,
) : LinearLayout(context) {
    private val touch = context.dp(48)
    private val maxResultWidth = context.dp(120)
    private val minCategoriesWidth = touch * categories.size
    @Volatile private var active = false
    @Volatile private var generation = 0L
    private var displayedOffer: ArithmeticCommittedOffer.Offer? = null

    private val categoryContent = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // Scroll the strip when the viewport is narrower than eight touch targets.
            val contentWidth = maxOf(minCategoriesWidth, MeasureSpec.getSize(widthMeasureSpec))
            super.onMeasure(MeasureSpec.makeMeasureSpec(contentWidth, MeasureSpec.EXACTLY), heightMeasureSpec)
        }
    }.apply {
        addView(tabs.root, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
    internal val categoryScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        addView(categoryContent, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }
    internal val resultButton = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 16f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(context.dp(8), 0, context.dp(8), 0)
        isFocusable = true
        visibility = View.GONE
        theme.bind(this) { view, palette ->
            view.setTextColor(palette.altKeyTextColor)
            view.background = rippleDrawable(palette.keyPressHighlightColor)
        }
        setOnClickListener {
            val offer = displayedOffer ?: return@setOnClickListener
            if (!active || !isAttachedToWindow) return@setOnClickListener
            // Remove the visible action before invoking the editor so a second tap cannot replay it.
            displayedOffer = null
            visibility = View.GONE
            if (!commitOffer(offer)) ArithmeticCommittedSuggestions.discard(offer)
        }
    }
    private val listener: () -> Unit = {
        val expected = generation
        post { if (active && generation == expected) refresh() }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        for (index in categories.indices) {
            val tab = tabs.root.getChildAt(index) ?: continue
            tab.minimumWidth = touch
            tab.contentDescription = if (index == 0) context.localizedResources().getString(R.string.i18n_input_picker_recent)
                else categories[index].label
        }
        addView(categoryScroll, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(resultButton, LayoutParams(touch, LayoutParams.MATCH_PARENT))
    }

    fun activate() {
        if (active) return
        active = true
        generation++
        ArithmeticCommittedSuggestions.addChangeListener(listener)
        refresh()
    }

    fun deactivate() {
        active = false
        generation++
        ArithmeticCommittedSuggestions.removeChangeListener(listener)
        displayedOffer = null
        resultButton.visibility = View.GONE
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        refresh()
    }

    private fun refresh() {
        val offer = if (active) currentOffer() else null
        // On very narrow views keep categories accessible and let the standard candidate bar
        // expose the still-pending offer after the picker closes.
        if (offer == null || width < touch * 2) {
            displayedOffer = null
            resultButton.visibility = View.GONE
            return
        }
        displayedOffer = offer
        val label = "ƒ${offer.result}"
        val measuredLabel = ceil(resultButton.paint.measureText(label)).toInt()
        val actionWidth = (measuredLabel + resultButton.paddingLeft + resultButton.paddingRight)
            .coerceIn(touch, minOf(maxResultWidth, width - touch))
        val params = resultButton.layoutParams as LayoutParams
        if (params.width != actionWidth) {
            params.width = actionWidth
            resultButton.layoutParams = params
        }
        resultButton.text = label
        resultButton.contentDescription = context.localizedResources().getString(R.string.i18n_m2_calculator_result_desc) + " " + offer.result
        resultButton.visibility = View.VISIBLE
    }
}
