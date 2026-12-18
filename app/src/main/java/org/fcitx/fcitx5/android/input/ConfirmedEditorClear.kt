// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun InputConnection.clearConfirmedEditorSelection(
    previousStart: Int,
    previousEnd: Int,
    isCurrent: () -> Boolean
): Boolean {
    if (!isCurrent()) return false
    beginBatchEdit()
    try {
        finishComposingText()
        // A remote editor can reject selectAll after the transport has reported success.
        val verified = performContextMenuAction(android.R.id.selectAll) &&
            withContext(Dispatchers.IO) { hasEntireEditorSelected() }
        if (!isCurrent()) return false
        if (verified && commitText("", 1)) {
            setSelection(0, 0)
            return true
        }
        if (previousStart >= 0 && previousEnd >= 0) setSelection(previousStart, previousEnd)
        return false
    } finally {
        endBatchEdit()
    }
}

private fun InputConnection.hasEntireEditorSelected(): Boolean {
    val selected = getExtractedText(ExtractedTextRequest(), 0) ?: return false
    val length = selected.text?.length ?: return false
    if (selected.startOffset != 0 || selected.partialStartOffset != -1 || selected.partialEndOffset != -1 ||
        selected.selectionStart != 0 || selected.selectionEnd != length
    ) return false
    // A host may report a prefix starting at zero. Check that nothing follows the selection.
    return getTextAfterCursor(1, 0)?.isEmpty() == true
}
