// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionStateMachineTest {

    @Test
    fun happyPath() {
        val machine = SessionStateMachine()
        assertEquals(SessionStateMachine.State.STARTING, machine.transition(SessionStateMachine.Event.START_INPUT))
        assertEquals(SessionStateMachine.State.COMPOSING, machine.transition(SessionStateMachine.Event.FIRST_EDIT))
        assertEquals(SessionStateMachine.State.COMMITTED, machine.transition(SessionStateMachine.Event.COMMIT))
        assertEquals(SessionStateMachine.State.COMPOSING, machine.transition(SessionStateMachine.Event.FIRST_EDIT))
        assertEquals(SessionStateMachine.State.DETACHED, machine.transition(SessionStateMachine.Event.FINISH_INPUT))
    }

    @Test
    fun resetReturnsToStarting() {
        val machine = SessionStateMachine()
        machine.transition(SessionStateMachine.Event.START_INPUT)
        machine.transition(SessionStateMachine.Event.FIRST_EDIT)
        assertEquals(SessionStateMachine.State.STARTING, machine.transition(SessionStateMachine.Event.RESET))
    }

    @Test
    fun illegalTransitionsAreReportedAndIgnored() {
        val reported = mutableListOf<Pair<SessionStateMachine.State, SessionStateMachine.Event>>()
        val machine = SessionStateMachine { state, event -> reported += state to event }
        assertEquals(SessionStateMachine.State.IDLE, machine.transition(SessionStateMachine.Event.COMMIT))
        assertEquals(SessionStateMachine.State.IDLE, machine.transition(SessionStateMachine.Event.FIRST_EDIT))
        assertEquals(listOf(SessionStateMachine.State.IDLE to SessionStateMachine.Event.COMMIT,
            SessionStateMachine.State.IDLE to SessionStateMachine.Event.FIRST_EDIT), reported)
    }

    @Test
    fun detachedRequiresStartInput() {
        val machine = SessionStateMachine()
        machine.transition(SessionStateMachine.Event.START_INPUT)
        machine.transition(SessionStateMachine.Event.FINISH_INPUT)
        assertEquals(SessionStateMachine.State.DETACHED, machine.transition(SessionStateMachine.Event.FIRST_EDIT))
        assertEquals(SessionStateMachine.State.STARTING, machine.transition(SessionStateMachine.Event.START_INPUT))
    }
}