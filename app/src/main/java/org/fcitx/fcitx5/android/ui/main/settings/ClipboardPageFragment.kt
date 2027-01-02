// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.slider.Slider
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardRetention.HOURS_PER_DAY
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment

class ClipboardPageFragment : PaddingPreferenceFragment() {
    companion object {
        const val RETENTION_KEY = "clipboard_retention_hours"
    }

    override val compactPreferenceRows = true

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        preferenceScreen = screen
        screen.addPreference(object : Preference(ctx) {
            init {
                key = RETENTION_KEY
                layoutResource = R.layout.manual_retention
                isSelectable = false
            }

            override fun onBindViewHolder(holder: PreferenceViewHolder) {
                super.onBindViewHolder(holder)
                val slider = holder.findViewById(R.id.manual_hours) as Slider
                val label = holder.findViewById(R.id.manual_hours_value) as TextView
                val hours = ClipboardManager.RETENTION_HOUR_OPTIONS
                val labels = hours.map {
                    if (it <= HOURS_PER_DAY) ctx.getString(R.string.manual_hours, it)
                    else ctx.getString(R.string.manual_days, it / HOURS_PER_DAY)
                }
                val ticks = holder.findViewById(R.id.manual_retention_ticks) as LinearLayout
                ticks.removeAllViews()
                for (textLabel in labels) {
                    ticks.addView(AppCompatTextView(ctx).apply {
                        text = textLabel
                        gravity = Gravity.CENTER
                        maxLines = 1
                        setTextColor(label.textColors)
                        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 9, 13, 1, TypedValue.COMPLEX_UNIT_SP)
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
                fun save() {
                    val selected = hours[slider.value.toInt()]
                    if (selected != ClipboardManager.retentionHours()) {
                        viewLifecycleOwner.lifecycleScope.launch { ClipboardManager.setRetentionHours(selected) }
                    }
                }
                slider.clearOnChangeListeners()
                slider.clearOnSliderTouchListeners()
                slider.styleControl(label, discrete = true)
                slider.valueTo = hours.lastIndex.toFloat()
                slider.stepSize = 1f
                slider.value = hours.indexOf(ClipboardManager.retentionHours()).coerceAtLeast(0).toFloat()
                slider.setLabelFormatter { labels[it.toInt()] }
                fun display(value: Float) {
                    label.text = labels[value.toInt()]
                    androidx.core.view.ViewCompat.setStateDescription(slider, label.text)
                }
                display(slider.value)
                var dragging = false
                slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                    override fun onStartTrackingTouch(slider: Slider) { dragging = true }
                    override fun onStopTrackingTouch(slider: Slider) { dragging = false; save() }
                })
                slider.addOnChangeListener { _, value, user ->
                    display(value)
                    if (user && !dragging) save()
                }
            }
        })
    }
}
