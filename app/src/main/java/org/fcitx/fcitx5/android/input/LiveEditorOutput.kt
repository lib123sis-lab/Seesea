// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.view.inputmethod.InputConnection
import android.view.inputmethod.ExtractedTextRequest

/**
 * One provisional span in the real editor, independent of the keyboard's internal preedit.
 * Only the main thread calls these functions. Never delete surrounding text to simulate a span.
 */
internal class LiveEditorOutput(
    private val host: InputConnection,
    start: Int,
    end: Int,
    private val original: String,
    private val current: () -> Boolean
) {
    internal val anchor = minOf(start, end)
    private val initialEnd = maxOf(start, end)
    private var written = ""
    private var pending: String? = null
    var waiting = false
        private set
    private var closed = false
    private var left: String? = null
    private var right: String? = null
    var touched = false
        private set
    val cursor get() = anchor + written.length
    val interrupted get() = closed

    fun abandon() {
        closed = true
        pending = null
    }

    private fun matches(): Boolean {
        if (closed || !current() || anchor < 0 || initialEnd - anchor != original.length) return false
        val snapshot = host.getExtractedText(ExtractedTextRequest().apply {
            hintMaxChars = maxOf(2048, written.length + original.length + 128)
        }, 0) ?: return false
        val text = snapshot.text ?: return false
        val a = anchor - snapshot.startOffset
        val b = (if (touched) cursor else initialEnd) - snapshot.startOffset
        if (a < 0 || b > text.length ||
            minOf(snapshot.selectionStart, snapshot.selectionEnd) != (if (touched) b else a) ||
            maxOf(snapshot.selectionStart, snapshot.selectionEnd) != b ||
            text.subSequence(a, b).toString() != (if (touched) written else original)) return false
        val before = text.subSequence(maxOf(0, a - 24), a).toString()
        val after = text.subSequence(b, minOf(text.length, b + 24)).toString()
        if (left == null) {
            left = before
            right = after
        }
        return left == before && right == after && current()
    }

    fun canPreview() = runCatching { matches() }.getOrDefault(false)

    fun preview(value: String): Boolean {
        if (closed || !current()) return false
        if (waiting) {
            pending = value
            return true
        }
        if ((value == written && touched) || (!touched && value.isEmpty())) return true
        return runCatching {
            if (!matches()) return@runCatching false
            val previous = written
            val first = !touched
            if (!host.setComposingText(value, 1)) return@runCatching false
            touched = true
            written = value
            // Equal-length updates need not trigger another selection notification.
            waiting = first || previous.length != value.length
            true
        }.getOrDefault(false).also { if (!it) abandon() }
    }

    fun selection(start: Int, end: Int, composingStart: Int, composingEnd: Int): Boolean {
        if (closed || !current()) return false
        if (!touched) return minOf(start, end) == anchor && maxOf(start, end) == initialEnd &&
            composingStart < 0 && composingEnd < 0
        if (start != cursor || end != cursor ||
            (written.isNotEmpty() && (composingStart != anchor || composingEnd != cursor)) ||
            (written.isEmpty() && composingStart >= 0 && composingStart != anchor)) {
            abandon()
            return false
        }
        waiting = false
        val next = pending
        pending = null
        return next == null || preview(next)
    }

    /** Finish the owned span once. If the editor did not acknowledge it, never append another copy. */
    fun finish(value: String? = null): Boolean {
        if (closed) return false
        val ok = runCatching {
            if (!touched) return@runCatching value == null || (matches() && host.commitText(value, 1))
            if (!matches()) return@runCatching false
            val final = value ?: written
            if (final == written) host.finishComposingText()
            else if (!waiting && host.commitText(final, 1)) {
                written = final
                true
            } else false
        }.getOrDefault(false)
        abandon()
        return ok
    }

    fun rollback(): Boolean = if (touched) finish(original) else { abandon(); true }
}
