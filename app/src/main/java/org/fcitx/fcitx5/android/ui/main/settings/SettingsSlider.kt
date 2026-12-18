// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.res.ColorStateList
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import com.google.android.material.slider.TickVisibilityMode
import org.fcitx.fcitx5.android.R
import kotlin.math.roundToInt

/** Apply after clearing listeners on recycled rows. The caller owns value changes and persistence. */
internal fun Slider.styleControl(amount: TextView, discrete: Boolean) {
    fun px(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()
    val accent = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.settings_accent))
    val inactive = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.settings_accent_soft))
    val secondary = ContextCompat.getColor(context, R.color.settings_secondary)
    minimumHeight = px(48)
    labelBehavior = LabelFormatter.LABEL_GONE
    if (!discrete) setTickVisibilityMode(TickVisibilityMode.TICK_VISIBILITY_HIDDEN)
    setTrackHeight(px(8))
    setTrackCornerSize(px(4))
    setTrackInsideCornerSize(px(3))
    setTrackStopIndicatorSize(0)
    setThumbWidth(px(if (discrete) 14 else 8))
    setThumbHeight(px(28))
    setThumbTrackGapSize(px(4))
    setThumbElevation(0f)
    setTrackActiveTintList(accent)
    setTrackInactiveTintList(inactive)
    setThumbTintList(accent)
    setHaloTintList(accent)
    if (discrete) {
        setTickActiveTintList(inactive)
        setTickInactiveTintList(accent)
    }
    amount.fontFeatureSettings = "tnum"
    amount.setTextColor(secondary)
    addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
        override fun onStartTrackingTouch(slider: Slider) { amount.setTextColor(accent) }
        override fun onStopTrackingTouch(slider: Slider) { amount.setTextColor(secondary) }
    })
}
