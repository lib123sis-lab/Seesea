// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

/**
 * Explicit lifecycle for one input session. The candidate pipeline used to infer its state from
 * scattered booleans; illegal combinations are now reported instead of silently drifting.
 */
class SessionStateMachine(private val onIllegal: (State, Event) -> Unit = { _, _ -> }) {

    enum class State { IDLE, STARTING, COMPOSING, COMMITTED, DETACHED }

    enum class Event { START_INPUT, FIRST_EDIT, COMMIT, RESET, FINISH_INPUT }

    var state: State = State.IDLE
        private set

    fun transition(event: Event): State {
        val next = allowed(state, event)
        if (next == null) {
            onIllegal(state, event)
            return state
        }
        state = next
        return state
    }

    fun reset() {
        state = State.IDLE
    }

    private fun allowed(state: State, event: Event): State? = when (state) {
        State.IDLE -> if (event == Event.START_INPUT) State.STARTING else null
        State.STARTING -> when (event) {
            Event.FIRST_EDIT -> State.COMPOSING
            Event.RESET -> State.IDLE
            Event.FINISH_INPUT -> State.DETACHED
            else -> null
        }
        State.COMPOSING -> when (event) {
            Event.COMMIT -> State.COMMITTED
            Event.RESET -> State.STARTING
            Event.FINISH_INPUT -> State.DETACHED
            else -> null
        }
        State.COMMITTED -> when (event) {
            Event.FIRST_EDIT -> State.COMPOSING
            Event.RESET -> State.STARTING
            Event.FINISH_INPUT -> State.DETACHED
            else -> null
        }
        State.DETACHED -> if (event == Event.START_INPUT) State.STARTING else null
    }
}