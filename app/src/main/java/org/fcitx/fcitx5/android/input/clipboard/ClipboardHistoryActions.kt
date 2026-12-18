// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardRowFingerprint

/** Per-window undo journal. Async completions must still belong to the same attached history. */
internal class ClipboardHistoryActions(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ui: ClipboardUi,
    private val currentRevision: () -> Long,
    private val historyActive: (Long) -> Boolean,
    private val hint: (String) -> Unit,
    private val refresh: () -> Unit,
) {
    private val clipboardHistory by lazy {
        ClipboardDeleteJournal(object : ClipboardDeleteJournal.Store<ClipboardRowFingerprint> {
            override suspend fun delete(ids: List<Int>) = ClipboardManager.historyDelete(ids)
            override suspend fun deleteAll(skipPinned: Boolean) = ClipboardManager.historyDeleteAll(skipPinned)
            override suspend fun restore(items: List<ClipboardRowFingerprint>) = ClipboardManager.historyRestore(items)
            override suspend fun redo(items: List<ClipboardRowFingerprint>) = ClipboardManager.historyRedo(items)
        })
    }
    private suspend fun historyOperation(
        action: suspend () -> ClipboardDeleteJournal.Result,
    ): ClipboardDeleteJournal.Result {
        val revision = currentRevision()
        if (!historyActive(revision)) return ClipboardDeleteJournal.Result.EMPTY
        val result = action()
        if (!historyActive(revision)) return ClipboardDeleteJournal.Result.EMPTY
        when (result) {
            ClipboardDeleteJournal.Result.STALE -> hint(context.getString(R.string.clipboard_history_stale))
            ClipboardDeleteJournal.Result.FAILED -> hint(context.getString(R.string.clipboard_history_failed))
            ClipboardDeleteJournal.Result.APPLIED -> {
                refresh()
            }
            ClipboardDeleteJournal.Result.EMPTY -> Unit
        }
        return result
    }

    fun deleteEntries(ids: List<Int>) {
        if (ids.isEmpty()) return
        scope.launch {
            if (historyOperation { clipboardHistory.delete(ids) } == ClipboardDeleteJournal.Result.APPLIED && ui.root.isAttachedToWindow)
                showUndoSnackbar()
        }
    }

    suspend fun deleteAllEntries(skipPinned: Boolean) {
        if (historyOperation { clipboardHistory.deleteAll(skipPinned) } == ClipboardDeleteJournal.Result.APPLIED && ui.root.isAttachedToWindow)
            showUndoSnackbar()
    }

    private fun undoClipboardDelete() {
        ui.hideUndoSnackbar()
        scope.launch {
            if (historyOperation { clipboardHistory.undo() } == ClipboardDeleteJournal.Result.APPLIED && ui.root.isAttachedToWindow) {
                ui.showUndoSnackbar(context.getString(R.string.undo) + " · " + context.getString(R.string.clipboard_redo)) {
                    redoClipboardDelete()
                }
            }
        }
    }

    private fun redoClipboardDelete() {
        ui.hideUndoSnackbar()
        scope.launch {
            if (historyOperation { clipboardHistory.redo() } == ClipboardDeleteJournal.Result.APPLIED && ui.root.isAttachedToWindow)
                showUndoSnackbar()
        }
    }

    private fun showUndoSnackbar() {
        ui.showDeleteUndoSnackbar(clipboardHistory.latestDeletionSize) { undoClipboardDelete() }
    }
}
