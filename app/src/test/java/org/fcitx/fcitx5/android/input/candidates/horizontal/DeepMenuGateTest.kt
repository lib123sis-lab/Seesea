package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class DeepMenuGateTest {
    @Test fun rejectsDifferentEventEvenWhenOtherwiseIdentical() {
        val event = Any(); val connection = Any()
        val gate = DeepMenuGate(event, connection, 1, 2, 3, 16, 0)
        assertTrue(gate.current(event, connection, 1, 2, 3, 16, 0))
        assertFalse(gate.current(Any(), connection, 1, 2, 3, 16, 0))
    }
    @Test fun rejectsEditorSessionAndPageChanges() {
        val event = Any(); val connection = Any()
        val gate = DeepMenuGate(event, connection, 1, 2, 3, 16, 0)
        assertFalse(gate.current(event, Any(), 1, 2, 3, 16, 0))
        assertFalse(gate.current(event, connection, 9, 2, 3, 16, 0))
        assertFalse(gate.current(event, connection, 1, 9, 3, 16, 0))
        assertFalse(gate.current(event, connection, 1, 2, 9, 16, 0))
        assertFalse(gate.current(event, connection, 1, 2, 3, 32, 0))
        assertFalse(gate.current(event, connection, 1, 2, 3, 16, 1))
    }
}
