/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import android.content.Context
import android.content.res.TypedArray
import android.util.AttributeSet
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.preference.DialogPreference
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.setOnChangeListener
import splitties.dimensions.dp
import splitties.resources.resolveThemeAttribute
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.horizontalMargin
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.seekBar
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.verticalMargin
import splitties.views.gravityHorizontalCenter
import splitties.views.textAppearance
import android.util.TypedValue
import android.view.Gravity
import android.view.View

/**
 * Custom preference which represents a seek bar which shows the current value in the summary. The
 * value can be changed by clicking on the preference, which brings up a dialog which a seek bar.
 * This implementation also allows for a min / max step value, while being backwards compatible.
 *
 * @property min The minimum value of the seek bar. Must not be greater or equal than [max].
 * @property max The maximum value of the seek bar. Must not be lesser or equal than [min].
 * @property step The step in which the seek bar increases per move. If the provided value is less
 *  than 1, 1 will be used as step.
 * @property unit The unit to show after the value. Set to an empty string to disable this feature.
 */
class DialogSeekBarPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.preference.R.attr.preferenceStyle
) : DialogPreference(context, attrs, defStyleAttr) {

    private var value = 0
    var min: Int
    var max: Int
    var step: Int
    var unit: String

    var default: Int = 0
    var defaultLabel: String? = null

    init {
        context.theme.obtainStyledAttributes(attrs, R.styleable.DialogSeekBarPreference, 0, 0).run {
            try {
                min = getInteger(R.styleable.DialogSeekBarPreference_min, 0)
                max = getInteger(R.styleable.DialogSeekBarPreference_max, 100)
                step = getInteger(R.styleable.DialogSeekBarPreference_step, 1)
                unit = getString(R.styleable.DialogSeekBarPreference_unit) ?: ""
                if (getBoolean(R.styleable.DialogSeekBarPreference_useSimpleSummaryProvider, false)) {
                    summaryProvider = SimpleSummaryProvider
                }
            } finally {
                recycle()
            }
        }
    }

    override fun persistInt(value: Int): Boolean {
        return super.persistInt(value).also {
            if (it) this@DialogSeekBarPreference.value = value
        }
    }

    override fun setDefaultValue(defaultValue: Any?) {
        super.setDefaultValue(defaultValue)
        default = defaultValue as? Int ?: 0
    }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any {
        return a.getInteger(index, default)
    }

    override fun onSetInitialValue(defaultValue: Any?) {
        value = getPersistedInt(defaultValue as? Int ?: default)
    }

    override fun onClick() {
        showSeekBarDialog()
    }

    /**
     * Shows the seek bar dialog.
     */
    /** Preview widgets shown above the seek bar, refreshed with the in-dialog value only. */
    private class DialogPreview(val view: View, val refresh: (Int) -> Unit)

    private fun showSeekBarDialog() {
        val valueText = context.textView {
            text = textForValue(value)
            textAppearance = context.resolveThemeAttribute(android.R.attr.textAppearanceListItem)
        }
        val seekBar = context.seekBar {
            max = progressForValue(this@DialogSeekBarPreference.max)
            progress = progressForValue(value)
        }
        val preview = buildPreview(seekBar, valueText)
        seekBar.setOnChangeListener {
            val next = valueForProgress(it)
            valueText.text = textForValue(next)
            preview?.refresh(next)
        }
        preview?.refresh(value)
        val dialogContent = context.verticalLayout {
            gravity = gravityHorizontalCenter
            if (dialogMessage != null) {
                val messageText = textView { text = dialogMessage }
                add(messageText, lParams {
                    verticalMargin = dp(8)
                    horizontalMargin = dp(24)
                })
            }
            preview?.let {
                add(it.view, lParams {
                    width = matchParent
                    horizontalMargin = dp(24)
                    topMargin = dp(16)
                })
            }
            add(valueText, lParams {
                verticalMargin = dp(16)
            })
            add(seekBar, lParams {
                width = matchParent
                horizontalMargin = dp(10)
                bottomMargin = dp(10)
            })
        }
        materialDialogBuilder(context)
            .setTitle(this@DialogSeekBarPreference.dialogTitle)
            .setView(dialogContent)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val value = valueForProgress(seekBar.progress)
                setValue(value)
            }
            .setNeutralButton(R.string.default_) { _, _ ->
                setValue(default)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Per-preference sample previews: the candidate font size shows a live "你好世界" sample, the
     * emoji size shows eight live emoji glyphs; both can jump back to the default with a capsule.
     * Previews never persist anything: the OK button still owns the write.
     */
    private fun buildPreview(
        seekBar: android.widget.SeekBar,
        valueText: android.widget.TextView
    ): DialogPreview? = when (key) {
        KEY_CANDIDATE_FONT_SIZE -> candidateFontPreview(seekBar, valueText)
        KEY_EMOJI_SIZE -> emojiSizePreview(seekBar, valueText)
        else -> null
    }

    /** Capsule button that resets the dialog to the default value. */
    private fun previewCapsule(labelRes: Int, onReset: () -> Unit): android.widget.TextView {
        val capsule = context.textView {
            text = context.getString(labelRes)
            gravity = Gravity.CENTER
            textSize = 13f
            isClickable = true
            isFocusable = true
        }
        capsule.setPadding(dpFor(18), dpFor(8), dpFor(18), dpFor(8))
        capsule.setOnClickListener { onReset() }
        return capsule
    }

    private fun previewCapsuleState(capsule: android.widget.TextView, atDefault: Boolean) {
        capsule.background = ContextCompat.getDrawable(
            context,
            if (atDefault) R.drawable.seesea_pill_selected else R.drawable.seesea_pill_outline
        )
        capsule.setTextColor(
            ContextCompat.getColor(
                context,
                if (atDefault) R.color.settings_accent else R.color.settings_secondary
            )
        )
    }

    private fun previewValueText(valueText: android.widget.TextView, current: Int) {
        val atDefault = current == default
        valueText.text = textForValue(current) +
            if (atDefault) " · " + context.getString(R.string.default_) else ""
    }

    private fun candidateFontPreview(
        seekBar: android.widget.SeekBar,
        valueText: android.widget.TextView
    ): DialogPreview {
        val sample = context.textView {
            text = context.getString(R.string.settings_demo_candidate_text)
            gravity = Gravity.CENTER
            textAppearance = context.resolveThemeAttribute(android.R.attr.textAppearanceListItem)
            setTextColor(ContextCompat.getColor(context, R.color.settings_text))
        }
        val capsule = previewCapsule(R.string.settings_demo_system_font) {
            seekBar.progress = progressForValue(default)
        }
        val refresh: (Int) -> Unit = { current ->
            sample.setTextSize(TypedValue.COMPLEX_UNIT_SP, current.toFloat())
            previewCapsuleState(capsule, current == default)
            previewValueText(valueText, current)
        }
        val container = context.verticalLayout {
            gravity = gravityHorizontalCenter
            add(sample, lParams {
                width = matchParent
                bottomMargin = dp(4)
            })
            add(capsule, lParams {
                gravity = gravityHorizontalCenter
                topMargin = dp(4)
            })
        }
        return DialogPreview(container, refresh)
    }

    private fun emojiSizePreview(
        seekBar: android.widget.SeekBar,
        valueText: android.widget.TextView
    ): DialogPreview {
        val glyphs = EMOJI_PREVIEW.map { glyph ->
            context.textView {
                text = glyph
                gravity = Gravity.CENTER
                setPadding(dpFor(2), 0, dpFor(2), 0)
            }
        }
        val preset = previewCapsule(R.string.settings_demo_emoji_preset) {
            seekBar.progress = progressForValue(default)
        }
        val row = context.horizontalLayout {
            gravity = Gravity.CENTER
            glyphs.forEach { addView(it) }
        }
        val refresh: (Int) -> Unit = { current ->
            glyphs.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_SP, current.toFloat()) }
            previewCapsuleState(preset, current == default)
            previewValueText(valueText, current)
        }
        val container = context.verticalLayout {
            gravity = gravityHorizontalCenter
            add(row, lParams {
                width = matchParent
                bottomMargin = dp(8)
            })
            add(preset, lParams {
                gravity = gravityHorizontalCenter
            })
        }
        return DialogPreview(container, refresh)
    }

    private fun dpFor(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        /** Candidate word font size: renders the live demo sample. */
        const val KEY_CANDIDATE_FONT_SIZE = "candidates_window_font_size"

        /** Emoji picker glyph size: renders the eight-emoji preview. */
        const val KEY_EMOJI_SIZE = "emoji_size"

        val EMOJI_PREVIEW = listOf("😀", "😃", "😄", "😁", "😆", "😅", "😂", "🤣")
    }
    private fun setValue(value: Int) {
        if (callChangeListener(value)) {
            persistInt(value)
            notifyChanged()
        }
    }

    /**
     * Converts the actual value to a progress value which the Android SeekBar implementation can
     * handle. (Android's SeekBar step is fixed at 1 and min at 0)
     *
     * @param value The actual value.
     * @return the internal value which is used to allow different min and step values.
     */
    private fun progressForValue(value: Int) = (value - min) / step

    /**
     * Converts the Android SeekBar value to the actual value.
     *
     * @param progress The progress value of the SeekBar.
     * @return the actual value which is ready to use.
     */
    private fun valueForProgress(progress: Int) = (progress * step) + min

    private fun textForValue(value: Int = this@DialogSeekBarPreference.value): String =
        if (value == default && defaultLabel != null) defaultLabel!! else "$value $unit"

    object SimpleSummaryProvider : SummaryProvider<DialogSeekBarPreference> {
        override fun provideSummary(preference: DialogSeekBarPreference): CharSequence {
            return preference.textForValue()
        }
    }
}
