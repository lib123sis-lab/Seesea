// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.content.Context
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.cursor.CursorTracker
import org.fcitx.fcitx5.android.utils.localizedResources
import org.fcitx.fcitx5.android.utils.toast

internal class ClearEditorConfirmation(
    private val service: FcitxInputMethodService,
    private val selection: CursorTracker
) {
    private var clearEditorDialog: AlertDialog? = null
    fun dismiss() { clearEditorDialog?.dismiss() }

    fun show(dialogContext: Context, originalStart: Int = -1, originalEnd: Int = -1) {
        if (clearEditorDialog?.isShowing == true) return
        val connection = service.currentInputConnection ?: return
        val session = service.inputSessionId
        fun valid() = session == service.inputSessionId && connection === service.currentInputConnection && service.isInputViewShown
        if (!valid()) return
        if (originalStart >= 0 && originalEnd >= 0) connection.setSelection(originalStart, originalEnd)
        val strings = dialogContext.localizedResources()
        val colors = org.fcitx.fcitx5.android.ui.common.ImeDialogColors.current()
        val dialog = org.fcitx.fcitx5.android.ui.common.materialDialogBuilder(dialogContext)
            .setBackground(colors.background(dialogContext))
            .setTitle(colors.label(strings.getText(R.string.i18n_input_clear_editor_title)))
            .setMessage(colors.label(strings.getText(R.string.i18n_input_clear_editor_message), colors.secondary))
            .setNegativeButton(strings.getText(R.string.i18n_input_clear_editor_cancel), null)
            .setPositiveButton(strings.getText(R.string.i18n_input_clear_editor_confirm)) { _, _ ->
                val movement = service.directEditGeneration
                fun ownsEdit() = valid() && movement == service.directEditGeneration
                if (ownsEdit()) service.postFcitxJob {
                    if (!ownsEdit()) return@postFcitxJob
                    reset()
                    withContext(Dispatchers.Main) {
                        if (connection.clearConfirmedEditorSelection(originalStart, originalEnd, ::ownsEdit)) selection.predict(0)
                        else if (ownsEdit()) dialogContext.toast(strings.getString(R.string.i18n_input_clear_editor_unsupported))
                    }
                }
            }.create()
        clearEditorDialog = dialog
        service.showDialog(dialog) {
            if (clearEditorDialog === dialog) clearEditorDialog = null
        }
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.setTextColor(colors.secondary)
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.setTextColor(colors.accent)
    }

}
