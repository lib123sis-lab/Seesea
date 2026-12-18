package org.fcitx.fcitx5.android.input.handwriting

import org.junit.Assert.*
import org.junit.Test

class KeyboardHandwritingModelGateTest {
    @Test fun missingSourceNeverConstructsModel() {
        var calls = 0
        val error = runCatching { KeyboardHandwritingModelGate.create(false) { calls++; Any() } }.exceptionOrNull()
        assertTrue(error is KeyboardHandwritingModelMissing)
        assertEquals(0, calls)
    }

    @Test fun availableSourceLeavesModelConstructionAndOtherFailuresUnchanged() {
        val model = Any()
        assertSame(model, KeyboardHandwritingModelGate.create(true) { model })
        val failure = IllegalStateException("failure")
        assertSame(failure, runCatching { KeyboardHandwritingModelGate.create<Any>(true) { throw failure } }.exceptionOrNull())
    }
}
