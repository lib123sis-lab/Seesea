/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

/**
 * S2: one place that decides whether a delayed action still belongs to the editor that started it.
 *
 * Input actions are queued: a key press captures the session, the edit generation and the
 * [android.view.inputmethod.InputConnection], then commits after the engine round-trip. If the
 * user switched editors (or the editor recreated its connection) in the meantime, the action must
 * be dropped rather than written into the new editor. Keeping the decision pure makes the race
 * matrix testable on the JVM with no Android objects beyond an identity token.
 */
object StaleEditGuard {

    /**
     * @param owner session id captured when the action was queued
     * @param session current input session id
     * @param connection editor connection captured when the action was queued
     * @param currentConnection editor connection right now
     * @param generation direct-edit generation captured when the action was queued
     * @param currentGeneration direct-edit generation right now
     * @param viewShown whether the input view is currently attached and shown
     */
    fun allows(
        owner: Long,
        session: Long,
        connection: Any?,
        currentConnection: Any?,
        generation: Long,
        currentGeneration: Long,
        viewShown: Boolean
    ): Boolean =
        owner == session &&
            connection != null &&
            connection === currentConnection &&
            generation == currentGeneration &&
            viewShown

    /** True when the action was queued for a different editor and must not be committed. */
    fun isStale(
        owner: Long,
        session: Long,
        connection: Any?,
        currentConnection: Any?,
        generation: Long,
        currentGeneration: Long,
        viewShown: Boolean
    ): Boolean = !allows(
        owner, session, connection, currentConnection, generation, currentGeneration, viewShown
    )
}
