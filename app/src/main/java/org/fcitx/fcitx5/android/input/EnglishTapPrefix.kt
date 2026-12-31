// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import java.lang.ref.WeakReference

/** Project only a contiguous word in the same editor. The engine owns commits.
 * Normally wait for preedit. A language switch is the last synchronous chance
 * to display pending taps before the host can close this input connection. */
internal class EnglishTapPrefix {
    private var connection: WeakReference<Any>? = null
    private var session = 0L
    private var movement = 0L
    private var lastKey = 0L
    private var lastTime = 0L
    private var letters = ""
    private var shown: String? = null

    fun clear() {
        connection = null
        letters = ""
        shown = null
    }

    private fun owns(editor: Any, owner: Long, revision: Long, now: Long, applied: String?) =
        connection?.get() === editor && session == owner && movement == revision &&
            now - lastTime in 0..600 && applied == shown

    fun tap(editor: Any, owner: Long, revision: Long, key: Long, now: Long, c: Char, applied: String?): String? {
        if (!owns(editor, owner, revision, now, applied) || key != lastKey + 1 || letters.length >= 32) {
            clear()
            if (applied != null) return null
            connection = WeakReference(editor)
            session = owner
            movement = revision
        }
        lastTime = now
        lastKey = key
        letters += c
        if (shown == null) return null
        shown = letters
        return letters
    }

    fun beforeSwitch(editor: Any, owner: Long, revision: Long, key: Long, now: Long, applied: String?): String? {
        if (shown != null || !owns(editor, owner, revision, now, applied) ||
            (key != lastKey && key != lastKey + 1)) return null
        shown = letters
        return letters
    }

    fun preedit(editor: Any, owner: Long, revision: Long, key: Long, now: Long, text: String,
                applied: String?, switching: Boolean = false): String? {
        if (!owns(editor, owner, revision, now, applied) ||
            (key != lastKey && !(switching && key == lastKey + 1)) ||
            text.isEmpty() || !letters.startsWith(text)) {
            clear()
            return null
        }
        shown = letters
        return letters.takeUnless { it == text }
    }
}
