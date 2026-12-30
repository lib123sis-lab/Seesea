/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

import android.os.Build
import android.view.inputmethod.InputConnection
import java.text.BreakIterator
import org.fcitx.fcitx5.android.input.preedit.DeleteBeforeCursorPlanner

/** Decide what can be deleted without retaining a connection or a copy of the editor's text. */
internal object EditorDeletion {
    enum class Backspace { KEY_EVENT, SELECTION, CODE_POINT }

    fun backspace(direct: Boolean, selected: Boolean, start: Int): Backspace = when {
        !direct -> Backspace.KEY_EVENT
        selected -> Backspace.SELECTION
        start <= 0 -> Backspace.KEY_EVENT
        else -> Backspace.CODE_POINT
    }

    enum class Span(val window: Int) {
        WORD(DeleteBeforeCursorPlanner.WORD_WINDOW_CHARS),
        SENTENCE(DeleteBeforeCursorPlanner.SENTENCE_WINDOW_CHARS);

        fun count(before: String): Int {
            if (before.isEmpty()) return 0
            val iterator = when (this) {
                WORD -> BreakIterator.getWordInstance()
                SENTENCE -> BreakIterator.getSentenceInstance()
            }
            iterator.setText(before)
            return DeleteBeforeCursorPlanner.resolve(before, iterator.preceding(before.length), window)
        }
    }

    // Editors report UTF-16 units. Read enough for surrogate pairs, then limit by code points.
    // A null response means the host does not expose surrounding text, unlike an empty response.
    inline fun boundedCount(requested: Int, read: (Int) -> CharSequence?): Int {
        if (requested <= 0) return 0
        val before = read(minOf(requested, 2_048) * 2) ?: return requested
        return minOf(requested, DeleteBeforeCursorPlanner.codePointCount(before.toString()))
    }
}

internal fun InputConnection.deleteAroundCursor(before: Int, after: Int, verifiedBefore: String? = null): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
        return deleteSurroundingTextInCodePoints(before, after)
    val prefix = if (before > 0) verifiedBefore ?: getTextBeforeCursor(minOf(before, 2048) * 2, 0) else null
    val suffix = if (after > 0) getTextAfterCursor(minOf(after, 2048) * 2, 0) else null
    val left = LegacyCursorDeletion.units(prefix, before, before = true) ?: return false
    val right = LegacyCursorDeletion.units(suffix, after, before = false) ?: return false
    return deleteSurroundingText(left, right)
}
