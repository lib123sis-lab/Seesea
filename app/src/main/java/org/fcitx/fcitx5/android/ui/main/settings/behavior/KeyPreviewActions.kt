// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.ActivityNotFoundException
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.core.text.HtmlCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.keycustom.KeyCommands
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.toolbar.ToolbarActions
import org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences
import org.fcitx.fcitx5.android.input.voice.VoiceEngineReport
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.AppUtil
import org.fcitx.fcitx5.android.utils.InputMethodUtil

/** Settings owns its own trial text. No gesture here can commit into the previous app. */
internal class KeyPreviewActions(
    private val page: KeyEditorPage,
    private val dialogs: KeyEditDialogs,
    private val navigate: (SettingsRoute) -> Unit,
    private val insert: (String) -> Unit
) {
    private val ctx get() = page.ctx
    private var clipboardLoad: Job? = null

    fun run(id: String): Boolean {
        clipboardLoad?.cancel()
        when (id) {
            "calculator" -> navigate(SettingsRoute.Calculator)
            "translation" -> navigate(SettingsRoute.Translation)
            "link" -> navigate(SettingsRoute.ClipboardSync)
            "clipboard" -> showClipboard()
            "voice" -> tryVoice()
            "theme" -> navigate(SettingsRoute.Theme)
            "settings", KeyCommands.SETTINGS -> AppUtil.launchSettingsHome(ctx)
            ToolbarLayout.NIGHT_ID -> ToolbarActions.toggleAppearance()
            ToolbarLayout.SYSTEM_SETTINGS_ID -> try {
                ctx.startActivity(ToolbarActions.systemSettingsIntent())
            } catch (_: ActivityNotFoundException) {
                page.toast(R.string.toolbar_system_settings_failed)
            } catch (_: SecurityException) {
                page.toast(R.string.toolbar_system_settings_failed)
            }
            ToolbarLayout.MANAGER_ID -> ToolbarPreferences.showDialog(ctx) { dialog ->
                dialog.setOnDismissListener { if (page.root.isAttachedToWindow) page.refresh() }
                dialogs.show(dialog)
            }
            else -> return false
        }
        return true
    }

    private fun showClipboard() {
        val owner = page.root.findViewTreeLifecycleOwner() ?: return page.toast(R.string.clipboard_history_failed)
        clipboardLoad = owner.lifecycleScope.launch {
            // The IME history listener may be idle while settings is in the foreground.
            val current = try {
                ctx.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            } catch (_: SecurityException) { null }
            val entries = try {
                ClipboardManager.pruneNow()
                ClipboardManager.recent(20)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current.isNullOrEmpty()) return@launch page.toast(R.string.clipboard_history_failed)
                emptyList()
            }
            if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                !page.root.isAttachedToWindow || !page.root.hasWindowFocus()) return@launch
            val texts = mutableListOf<String>()
            if (!current.isNullOrEmpty()) texts += current
            for (entry in entries) if (entry.text.isNotEmpty() && entry.text !in texts) texts += entry.text
            if (texts.isEmpty()) return@launch page.toast(R.string.i18n_input_clip_empty)
            val labels = texts.map { it.take(96).replace('\n', ' ') + if (it.length > 96) "…" else "" }.toTypedArray()
            val dialog = materialDialogBuilder(ctx)
                .setTitle(R.string.manual_recent)
                .setItems(labels) { _, index -> texts.getOrNull(index)?.let(insert) }
                .setNegativeButton(android.R.string.cancel, null)
                .create()
            dialog.setOnDismissListener {
                texts.clear()
                labels.fill("")
            }
            dialogs.show(dialog)
        }
    }

    /** Same explicit microphone step as VoiceModelsFragment.tryVoice, with an optional insert. */
    private fun tryVoice() {
        if (VoiceEngineReport.usesArmTranslation()) return page.toast(R.string.i18n_input_voice_asr_incompatible)
        if (!InputToolPreferences.enabled(ctx, InputToolPreferences.voiceTool("cn")))
            return page.toast(R.string.i18n_input_voice_language_disabled)
        if (!InputMethodUtil.isSelected()) {
            val hint = ctx.getString(R.string.select_ime_hint, ctx.getString(R.string.app_name))
            dialogs.show(materialDialogBuilder(ctx)
                .setMessage(HtmlCompat.fromHtml(hint, HtmlCompat.FROM_HTML_MODE_LEGACY))
                .setPositiveButton(R.string.select_ime) { _, _ -> InputMethodUtil.showPicker() }
                .setNegativeButton(android.R.string.cancel, null)
                .create())
            return
        }
        val editor = EditText(ctx).apply {
            minLines = 3
            setTextColor(page.ui.ink)
            setHintTextColor(page.ui.muted)
            setHint(R.string.manual_voice_hint)
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            isSaveEnabled = false
        }
        val dialog = materialDialogBuilder(ctx).setTitle(R.string.manual_voice_try)
            .setView(page.ui.stack(16).apply { addView(editor, -1, -2) })
            .setPositiveButton(R.string.i18n_input_voice_insert_draft) { _, _ ->
                editor.text.toString().takeIf { it.isNotEmpty() }?.let(insert)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            editor.requestFocus()
            editor.post {
                if (dialog.isShowing && editor.hasFocus()) ctx.getSystemService(InputMethodManager::class.java)
                    ?.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT)
            }
        }
        dialog.setOnDismissListener { editor.text.clear() }
        dialogs.show(dialog)
    }
}
