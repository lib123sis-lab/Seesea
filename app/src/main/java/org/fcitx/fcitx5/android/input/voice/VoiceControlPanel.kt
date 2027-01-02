/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.theme.MascotArtworkView
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.Theme
import android.content.Context
import org.fcitx.fcitx5.android.data.theme.ToolPhase
import org.fcitx.fcitx5.android.R
import android.content.res.ColorStateList
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import com.google.android.material.button.MaterialButton
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.data.theme.themeText

/** Recording controls share one lifetime. The window owns the session and all commands. */
internal class VoiceControlPanel(
    private val context: Context,
    private val materialContext: Context,
    private val theme: Theme,
    private val inline: Boolean,
    showOptions: (View) -> Unit,
    onRecordClick: () -> Unit,
    cancelDictation: () -> Unit,
    retry: () -> Unit,
    copyVoiceDraft: () -> Unit,
) {
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    fun button(label: String, prominent: Boolean = false, action: () -> Unit) = MaterialButton(materialContext).apply {
        text = label; isAllCaps = false; textSize = 14f
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48)
        setPadding(dp(8), 0, dp(8), 0)
        theme.bind(this) { view, palette ->
            val fill = if (prominent) palette.accentKeyBackgroundColor else palette.altKeyBackgroundColor
            val glass = ThemeManager.glassActive
            view.backgroundTintList = ColorStateList.valueOf(if (glass)
                androidx.core.graphics.ColorUtils.setAlphaComponent(fill, if (prominent) 220 else 155) else fill)
            view.strokeWidth = if (glass) dp(1) else 0
            if (glass) view.strokeColor = ColorStateList.valueOf(0x68ffffff)
            view.setTextColor(if (prominent) palette.accentKeyTextColor else palette.altKeyTextColor)
            view.rippleColor = ColorStateList.valueOf(palette.keyPressHighlightColor)
        }
        InputFeedbacks.bindPressHaptic(this)
        setOnClickListener { action() }
    }

    val status = VoiceStatusLine.create(materialContext).apply {
        text = context.getString(R.string.i18n_input_voice_preparing)
        maxLines = 2
        textSize = 13f
        includeFontPadding = false
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            this, 10, 13, 1, TypedValue.COMPLEX_UNIT_SP)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), 0, dp(4), 0)
        setOnClickListener { showOptions(this) }
        themeText(theme) { if (inline || ThemeManager.glassActive) it.keyTextColor else it.candidateCommentColor }
    }
    val waveform = VoiceWaveformView(materialContext).apply {
        theme.bind(this) { view, palette -> view.barColor = if (inline || ThemeManager.glassActive) palette.keyTextColor else palette.candidateTextColor }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val duration = TextView(materialContext).apply {
        text = "00:00"
        textSize = 11f
        gravity = Gravity.CENTER
        themeText(theme) { if (inline || ThemeManager.glassActive) it.keyTextColor else it.candidateCommentColor }
    }
    // Numeric level readout next to the waveform: the wave conveys motion, this line
    // answers "is the mic actually picking me up" at a glance and for screen readers.
    val levelLabel = TextView(materialContext).apply {
        text = context.getString(R.string.i18n_input_voice_level, "0")
        textSize = 11f
        gravity = Gravity.CENTER
        maxLines = 1
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            this, 8, 11, 1, TypedValue.COMPLEX_UNIT_SP
        )
        visibility = View.INVISIBLE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        themeText(theme) { if (inline || ThemeManager.glassActive) it.keyTextColor else it.candidateCommentColor }
    }
    val transcript = TextView(materialContext).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        setTextIsSelectable(true)
        contentDescription = context.getString(R.string.i18n_input_voice_preview_desc)
        themeText(theme) { it.keyTextColor }
        CandidateTypography.apply(this)
        setOnClickListener { showOptions(this) }
        setOnLongClickListener { showOptions(this); true }
    }
    val recordButton = button(context.getString(R.string.i18n_input_voice_record), prominent = true) {
        onRecordClick()
    }
        .apply { contentDescription = context.getString(R.string.i18n_input_voice_record_desc) }
    val companionArt = MascotArtworkView(materialContext).apply {
        pose = MascotArtworkView.Pose.Headphones; hideWhenOriginal = true
        requiresInputSession = true
        showPhase(ToolPhase.LISTEN_READY)
        InputFeedbacks.bindPressHaptic(this)
        setOnClickListener { reactToTap() }
    }
    val retryVoiceButton = button(context.getString(R.string.i18n_input_voice_retry), prominent = true) {
        retry()
    }
    val copyDraftButton = button(context.getString(R.string.i18n_input_voice_copy_draft)) { copyVoiceDraft() }
    val voiceRecovery = LinearLayout(materialContext).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        addView(retryVoiceButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        addView(copyDraftButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginStart = dp(8)
        })
    }
    val panel = LinearLayout(materialContext).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(2), dp(8), dp(2))
        addView(LinearLayout(materialContext).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(companionArt, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(status, LinearLayout.LayoutParams(0, dp(48), 1f))
            fun compact(view: MaterialButton, width: Int, gap: Int) {
                view.setSingleLine()
                view.insetTop = dp(8)
                view.insetBottom = dp(8)
                view.cornerRadius = dp(16)
                view.setPadding(dp(2), 0, dp(2), 0)
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    view, 9, 13, 1, TypedValue.COMPLEX_UNIT_SP)
                addView(view, LinearLayout.LayoutParams(dp(width), dp(48)).apply { marginStart = dp(gap) })
            }
            compact(recordButton, 48, 4)
            compact(button(context.getString(R.string.i18n_input_voice_cancel)) { cancelDictation() }.apply {
                contentDescription = context.getString(R.string.i18n_input_voice_cancel_desc)
            }, 48, 6)
        })
        addView(LinearLayout(materialContext).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(waveform, LinearLayout.LayoutParams(0, dp(22), 1f))
            addView(duration, LinearLayout.LayoutParams(dp(52), dp(22)))
            addView(levelLabel, LinearLayout.LayoutParams(dp(76), dp(22)).apply {
                marginStart = dp(4)
            })
        })
        // Recovery actions stay hidden during normal dictation and only appear after a
        // failure/timeout. Keeping them off the main row avoids accidental taps while talking.
        addView(voiceRecovery, LinearLayout.LayoutParams(-1, dp(48)))
    }
}
