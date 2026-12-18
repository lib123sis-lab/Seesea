// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.preference.Preference
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences
import org.fcitx.fcitx5.android.input.voice.VoiceEngineReport
import org.fcitx.fcitx5.android.input.voice.VoiceQualityPreferences
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder

/** SherpaVoiceModels always selects the bundled bilingual model. */
class VoiceModelsFragment : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        preferenceScreen = screen
        val tool = InputToolPreferences.voiceTool("cn")
        val compatible = !VoiceEngineReport.usesArmTranslation()
        val trial = ResourceModelPreferences.action(ctx, getString(R.string.manual_voice_try),
            getString(if (compatible) R.string.manual_voice_intro else R.string.i18n_input_voice_asr_incompatible)).apply {
            icon = androidx.core.content.ContextCompat.getDrawable(ctx, R.drawable.ic_baseline_keyboard_voice_24)
                ?.mutate()?.apply { setTint(androidx.core.content.ContextCompat.getColor(ctx, R.color.settings_accent)) }
            setOnPreferenceClickListener { tryVoice(); true }
        }
        screen.addPreference(trial)
        val toolbar = ResourceModelPreferences.toggle(ctx, getString(R.string.voice_toolbar_toggle)).apply {
            isChecked = "voice" !in (if ("voice" in ToolbarPreferences.mainOrder(ctx))
                ToolbarPreferences.hidden(ctx) else ToolbarPreferences.gridHidden(ctx))
            setOnPreferenceChangeListener { _, value ->
                ToolbarPreferences.setVisible(ctx, "voice", value as Boolean)
                true
            }
        }
        val punct = ResourceModelPreferences.toggle(ctx, getString(R.string.manual_punctuation)).apply {
            key = "voice_auto_punctuation"
            isChecked = VoiceQualityPreferences.autoPunctuation(ctx)
            setOnPreferenceChangeListener { _, value ->
                VoiceQualityPreferences.setAutoPunctuation(ctx, value as Boolean)
                true
            }
        }
        val prefs = ctx.getSharedPreferences("hy-languages", 0)
        val styles = listOf(getString(R.string.hy_dictation_literal)) + getString(R.string.hy_tone).split(",")
        fun selected() = (prefs.getInt("dictation_style", -1) + 1).takeIf { it in styles.indices } ?: 0
        val style = ResourceModelPreferences.action(ctx, getString(R.string.hy_dictation_style), styles[selected()]).apply {
            setOnPreferenceClickListener {
                glassDialogBuilder(ctx).setTitle(R.string.hy_dictation_style)
                    .setSingleChoiceItems(styles.toTypedArray(), selected()) { dialog, index ->
                        prefs.edit().putInt("dictation_style", index - 1).apply()
                        summary = styles[index]
                        dialog.dismiss()
                    }.show()
                true
            }
        }
        fun state(enabled: Boolean) {
            style.isEnabled = enabled
            trial.isEnabled = compatible && enabled
            toolbar.isEnabled = enabled
            punct.isEnabled = enabled
        }
        screen.addPreference(ResourceModelPreferences.toggle(ctx, getString(R.string.manual_voice_enable)).apply {
            key = "voice_enabled"
            isChecked = InputToolPreferences.enabled(ctx, tool)
            state(isChecked)
            setOnPreferenceChangeListener { _, value ->
                runCatching {
                    InputToolPreferences.setEnabled(ctx, tool, value as Boolean)
                    state(value)
                    true
                }.getOrElse {
                    summary = getString(R.string.i18n_models_voice_save_failed)
                    false
                }
            }
        })
        screen.addPreference(ResourceModelPreferences.overview(ctx, getString(R.string.manual_language),
            getString(R.string.i18n_models_voice_language_bilingual)))
        screen.addPreference(style)
        screen.addPreference(punct)
        screen.addPreference(toolbar)
    }

    private fun tryVoice() {
        val ctx = requireContext()
        val editor = EditText(ctx).apply {
            minLines = 3
            hint = getString(R.string.manual_voice_hint)
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            isSaveEnabled = false
        }
        val dialog = glassDialogBuilder(ctx).setTitle(R.string.manual_voice_try)
            .setView(editor).setPositiveButton(android.R.string.ok, null).create()
        dialog.setOnShowListener {
            editor.requestFocus()
            editor.post { ctx.getSystemService(InputMethodManager::class.java)?.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT) }
        }
        dialog.show()
    }
}
