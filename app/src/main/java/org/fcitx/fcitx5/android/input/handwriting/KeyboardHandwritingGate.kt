// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/** Immutable identity for the editor and ink that produced a candidate. */
internal object KeyboardHandwritingGate {
    data class State(
        val session: Long,
        val edit: Long,
        val connection: Any?,
        val toolRevision: Long,
        val visible: Boolean,
        val keyboard: Boolean,
        val password: Boolean,
        val preedit: Boolean,
        val toolEnabled: Boolean,
    )
    data class Stamp(val state: State, val inkRevision: Long)

    fun canOpen(state: State): Boolean = state.visible && state.keyboard && !state.password &&
        !state.preedit && state.toolEnabled && state.connection != null

    fun isCurrent(stamp: Stamp, current: State, inkRevision: Long): Boolean =
        canOpen(current) && stamp.inkRevision == inkRevision &&
            stamp.state.session == current.session && stamp.state.edit == current.edit &&
            stamp.state.toolRevision == current.toolRevision && stamp.state.connection === current.connection
}
