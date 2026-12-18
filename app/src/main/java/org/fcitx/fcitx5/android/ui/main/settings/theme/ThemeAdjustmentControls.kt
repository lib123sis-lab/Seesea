// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.os.Build
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import org.fcitx.fcitx5.android.ui.main.settings.styleControl
import com.google.android.material.slider.Slider
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager

internal object ThemeAdjustmentControls {
    fun bind(
        controls: LinearLayout, baseTheme: Theme, onSurface: Int, onSurfaceVariant: Int, primary: Int,
        binders: MutableList<() -> Unit>, draft: () -> KeycapStyle, setDraft: (KeycapStyle) -> Unit,
        render: () -> Unit
    ) {
        val ctx = controls.context
        fun dp(value: Int) = (ctx.resources.displayMetrics.density * value).toInt()
        fun getString(id: Int) = ctx.getString(id)
        fun text(label: String, size: Float, ink: Int) = TextView(ctx).apply {
            text = label
            textSize = size
            setTextColor(ink)
        }
        fun slider(label: Int, minimum: Int, read: KeycapStyle.() -> Int, update: KeycapStyle.(Int) -> KeycapStyle) {
            val caption = getString(label)
            fun display(value: Int) = if (label == R.string.theme_tone && value > 0) "+$value%"
                else if (label == R.string.cap_roundness && value == 0)
                getString(R.string.cap_auto) else "$value%"
            val line = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(4), dp(4), 0)
            }
            line.addView(text(caption, 15f, onSurface), LinearLayout.LayoutParams(0, -2, 1f))
            val amount = text(display(draft().read()), 13f, onSurfaceVariant).apply {
                gravity = Gravity.END
                fontFeatureSettings = "tnum"
                setPaddingRelative(dp(8), 0, 0, 0)
            }
            line.addView(amount, LinearLayout.LayoutParams(-2, -2))
            controls.addView(line)
            val bar = Slider(ctx).apply {
                contentDescription = caption
                valueFrom = minimum.toFloat()
                valueTo = 100f
                stepSize = 1f
                value = draft().read().toFloat()
                styleControl(amount, discrete = false)
                labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_FLOATING
                setLabelFormatter { display(it.toInt()) }
                ViewCompat.setStateDescription(this, amount.text)
                addOnChangeListener { slider, newValue, fromUser ->
                    val next = newValue.toInt()
                    amount.text = display(next)
                    ViewCompat.setStateDescription(slider, amount.text)
                    if (fromUser) {
                        setDraft(draft().update(next))
                        render()
                    }
                }
            }
            val resetParameter = {
                val value = KeycapStyle().read()
                if (value != draft().read()) {
                    setDraft(draft().update(value))
                    bar.value = value.toFloat()
                    render()
                }
            }
            line.setOnLongClickListener {
                resetParameter()
                true
            }
            ViewCompat.addAccessibilityAction(bar, getString(R.string.cap_reset)) { _, _ ->
                resetParameter()
                true
            }
            controls.addView(bar, LinearLayout.LayoutParams(-1, dp(48)))
            binders.add { bar.value = draft().read().toFloat() }
        }
        if (baseTheme is Theme.Custom && baseTheme.backgroundImage != null) {
            val motion = com.google.android.material.materialswitch.MaterialSwitch(ctx).apply {
                setText(R.string.theme_photo_motion)
                setTextColor(onSurface)
                textSize = 15f
                minHeight = dp(48)
                isChecked = draft().photoMotion
                setOnCheckedChangeListener { _, checked ->
                    if (checked != draft().photoMotion) {
                        setDraft(draft().copy(photoMotion = checked))
                        render()
                    }
                }
            }
            controls.addView(motion, LinearLayout.LayoutParams(-1, -2))
            binders.add { motion.isChecked = draft().photoMotion }
        }
        val showKeys = ThemeManager.prefs.keyBorder.getValue() || ThemeManager.isCharacter(baseTheme)
        for (adjustment in ThemeAdjustment.available(showKeys, Build.VERSION.SDK_INT)) {
            when (adjustment) {
                ThemeAdjustment.TONE -> slider(R.string.theme_tone, -100, { tone }) { copy(tone = it) }
                ThemeAdjustment.BLUR -> slider(R.string.cap_blur, 0, { blur }) { copy(blur = it) }
                ThemeAdjustment.OPACITY -> slider(R.string.cap_opacity, KeycapStyle.MIN_OPACITY, { opacity }) { copy(opacity = it) }
                ThemeAdjustment.CORNERS -> slider(R.string.cap_roundness, 0, { roundness }) { copy(roundness = it) }
            }
        }
        if (binders.isNotEmpty()) {
            controls.addView(text(getString(R.string.cap_reset), 14f, primary).apply {
                minimumHeight = dp(48)
                gravity = Gravity.CENTER
                setOnClickListener {
                    setDraft(KeycapStyle())
                    binders.forEach { it() }
                    render()
                }
            })
        }
    }
}
