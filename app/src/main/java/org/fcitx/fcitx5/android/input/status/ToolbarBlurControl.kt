// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.status

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.CandidateBarBackgroundStore
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.barInk
import splitties.dimensions.dp

/** Only the space between Back and the two trailing actions belongs to the slider. */
internal class ToolbarBlurControl(
    context: Context,
    private val preview: (Int) -> Unit
) : LinearLayout(context) {
    private val label = TextView(context).apply {
        setText(R.string.deck_blur)
        textSize = 13f
        setSingleLine()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val value = TextView(context).apply {
        textSize = 12f
        setSingleLine()
        gravity = Gravity.CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val slider = SeekBar(context).apply {
        max = 100
        progress = CandidateBarBackgroundStore.toolbarBlur(context)
        contentDescription = context.getString(R.string.deck_blur)
        setPadding(dp(14), 0, dp(14), 0)
    }
    val percent get() = slider.progress
    private var dragging = false

    init {
        gravity = Gravity.CENTER_VERTICAL
        visibility = INVISIBLE
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(slider, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(value, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        value.minWidth = kotlin.math.ceil(value.paint.measureText("100%")).toInt() + dp(4)
        value.text = "$percent%"
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                dragging = true
                value.paint.isFakeBoldText = true
                value.invalidate()
            }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                value.text = "$progress%"
                preview(progress)
                if (fromUser && !dragging) save()
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                value.paint.isFakeBoldText = false
                value.invalidate()
                save()
            }
        })
    }

    private fun save() = CandidateBarBackgroundStore.setToolbarBlur(context, percent)

    override fun onDetachedFromWindow() {
        if (dragging) save()
        value.paint.isFakeBoldText = false
        dragging = false
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val number = value.minWidth
        label.visibility = if (available >= dp(108) + number + label.paint.measureText(label.text.toString())) VISIBLE else GONE
        value.visibility = if (available >= dp(80) + number) VISIBLE else GONE
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun tint(palette: Theme) {
        val ink = palette.barInk
        label.setTextColor(ink)
        value.setTextColor(ink)
        val active = ColorStateList.valueOf(ink)
        slider.thumbTintList = active
        slider.progressTintList = active
        slider.progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 54))
    }
}
