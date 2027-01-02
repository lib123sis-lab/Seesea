// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

/** One main-thread callback. A real first page may overtake a queued placeholder frame. */
internal class StripDrawQueue {
    enum class Action { KEEP, FRAME, POST, UPGRADE }
    private var pending = Action.KEEP
    val scheduled get() = pending != Action.KEEP
    val promptPending get() = pending == Action.POST

    fun request(prompt: Boolean): Action {
        if (scheduled) {
            if (!prompt || pending != Action.FRAME) return Action.KEEP
            pending = Action.POST
            return Action.UPGRADE
        }
        pending = if (prompt) Action.POST else Action.FRAME
        return pending
    }

    fun consume(): Boolean {
        if (!scheduled) return false
        pending = Action.KEEP
        return true
    }
}
