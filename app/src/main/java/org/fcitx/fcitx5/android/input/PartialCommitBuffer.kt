// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner

/** Selected text awaiting a host write and the prefix libime may echo after that write. */
internal class PartialCommitBuffer(private val cancelFlush: () -> Unit) {
    @Volatile var pending = ""
        private set
    @Volatile var written = ""
        private set

    fun append(text: String) { pending += text }

    fun take(): String {
        val text = pending
        if (text.isNotEmpty()) {
            cancelFlush()
            pending = ""
        }
        return text
    }

    // A batch edit can re-enter the IME. Keep later selections behind the unsuccessful write.
    fun retry(text: String) { pending = text + pending }

    fun remainder(panel: String, selected: String): String {
        val tail = CommitRemainderPlanner.afterLastHanzi(panel)
        return if (tail != panel) tail else CommitRemainderPlanner.plan(panel, selected).remainder
    }

    fun markWritten(selected: String, panel: String, remainder: String) {
        written = CommitRemainderPlanner.writtenPrefix(written, selected, panel, remainder)
    }

    fun forgetWritten() { written = "" }

    /** Drop an engine echo once, leaving any newer pending selection and its timer intact. */
    fun consume(text: String, cursor: Int, fromEngine: Boolean): String? {
        val prefix = written
        written = ""
        val incoming = if (fromEngine && prefix.isNotEmpty() && text.startsWith(prefix)) {
            if (text.length == prefix.length && cursor < 0) return null
            text.substring(prefix.length)
        } else text
        return CommitRemainderPlanner.mergePending(take(), incoming, fromEngine)
    }
}
