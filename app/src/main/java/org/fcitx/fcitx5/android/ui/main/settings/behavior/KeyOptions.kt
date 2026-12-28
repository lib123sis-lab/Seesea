// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import org.fcitx.fcitx5.android.ui.main.settings.styleControl
import com.google.android.material.slider.Slider
import org.fcitx.fcitx5.android.data.InputFeedbacks
import androidx.preference.Preference
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.InputFeedbacks.InputFeedbackMode
import org.fcitx.fcitx5.android.data.prefs.AppPrefs

internal object KeyOptions {
    private val prefs get() = AppPrefs.getInstance().keyboard

    fun feedback(ctx: Context, vibration: Boolean): Preference = object : Preference(ctx) {
        private val mode = if (vibration) prefs.hapticOnKeyPress else prefs.soundOnKeyPress
        private val labels = listOf(R.string.v2_off, R.string.v2_system,
            R.string.v2_light, R.string.v2_medium, R.string.v2_strong).map { ctx.getString(it) }

        init {
            key = if (vibration) "v2_haptic" else "v2_audio"
            isPersistent = false
            isSelectable = false
            layoutResource = R.layout.feedback_level
            setTitle(if (vibration) R.string.v2_strength else R.string.v2_sound)
        }

        private fun selection() = when (mode.getValue()) {
            InputFeedbackMode.FollowingSystem -> 1
            InputFeedbackMode.Disabled -> 0
            InputFeedbackMode.Enabled -> if (!vibration) when (prefs.soundOnKeyPressVolume.getValue()) {
                in 1..35 -> 2
                in 76..100 -> 4
                else -> 3
            } else when (prefs.buttonPressVibrationMilliseconds.getValue()) {
                in 1..8 -> 2
                in 16..100 -> 4
                else -> 3
            }
        }

        private fun applyLevel(index: Int, anchor: android.view.View) {
            if (vibration && index >= 1) {
                val duration = intArrayOf(0, 0, 6, 12, 18)[index]
                val strength = intArrayOf(0, 0, 40, 88, 152)[index]
                prefs.buttonPressVibrationMilliseconds.setValue(duration)
                prefs.buttonLongPressVibrationMilliseconds.setValue(duration * 2)
                prefs.buttonPressVibrationAmplitude.setValue(strength)
                prefs.buttonLongPressVibrationAmplitude.setValue(strength * 3 / 2)
            } else if (!vibration) {
                prefs.soundOnKeyPressVolume.setValue(intArrayOf(0, 0, 20, 55, 100)[index])
            }
            mode.setValue(when (index) {
                0 -> InputFeedbackMode.Disabled
                1 -> InputFeedbackMode.FollowingSystem
                else -> InputFeedbackMode.Enabled
            })
            if (index == 1) InputFeedbacks.syncSystemPrefs()
            if (vibration) InputFeedbacks.hapticFeedback(anchor)
            else InputFeedbacks.soundEffect(InputFeedbacks.SoundEffect.Standard)
        }

        override fun onBindViewHolder(holder: androidx.preference.PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val row = holder.itemView
            val amount = row.findViewById<android.widget.TextView>(R.id.feedback_value)
            val bar = row.findViewById<Slider>(R.id.feedback_slider)
            row.findViewById<android.widget.TextView>(R.id.feedback_title).text = title
            bar.clearOnChangeListeners()
            bar.clearOnSliderTouchListeners()
            bar.styleControl(amount, discrete = true)
            bar.contentDescription = title
            bar.valueFrom = 0f
            bar.valueTo = labels.lastIndex.toFloat()
            bar.stepSize = 1f
            bar.value = selection().toFloat()
            bar.setLabelFormatter { labels[it.toInt()] }
            fun display(index: Int) {
                amount.text = labels[index]
                androidx.core.view.ViewCompat.setStateDescription(bar, labels[index])
            }
            display(selection())
            var dragging = false
            bar.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: Slider) { dragging = true }
                override fun onStopTrackingTouch(slider: Slider) {
                    dragging = false
                    applyLevel(slider.value.toInt(), slider)
                }
            })
            bar.addOnChangeListener { slider, value, fromUser ->
                display(value.toInt())
                if (fromUser && !dragging) applyLevel(value.toInt(), slider)
            }
        }
    }
}
