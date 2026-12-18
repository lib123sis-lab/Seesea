/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyDpPrewarmGateTest {
    @Test fun waitsForAFrameAndRunsOnlyOnceForTheCurrentLexicon() {
        val gate = NineKeyDpPrewarmGate()
        val attached = gate.newAttachment()
        assertNull(gate.reserve(1))
        assertTrue(gate.frameCommitted(attached))
        assertFalse(gate.frameCommitted(attached))
        val ticket = requireNotNull(gate.reserve(1))
        assertNull(gate.reserve(1))
        assertTrue(gate.begin(ticket, 1))
        assertNull(gate.reserve(1))
        val reopened = gate.newAttachment()
        assertTrue(gate.frameCommitted(reopened))
        assertNull(gate.reserve(1))
        assertTrue(gate.begin(requireNotNull(gate.reserve(2)), 2))
    }

    @Test fun detachAndReattachInvalidatePendingRunsAndOldFrameCallbacks() {
        val gate = NineKeyDpPrewarmGate()
        val first = gate.newAttachment()
        assertTrue(gate.frameCommitted(first))
        val oldRun = requireNotNull(gate.reserve(4))
        val second = gate.newAttachment()
        assertFalse(gate.begin(oldRun, 4))
        assertFalse(gate.frameCommitted(first))
        assertNull(gate.reserve(4))
        assertTrue(gate.frameCommitted(second))
        assertTrue(gate.begin(requireNotNull(gate.reserve(4)), 4))
    }

    @Test fun typingOrDictionaryReplacementCanInvalidateWorkBeforeItStarts() {
        val gate = NineKeyDpPrewarmGate()
        assertTrue(gate.frameCommitted(gate.newAttachment()))
        val queuedBeforeTyping = requireNotNull(gate.reserve(5))
        gate.cancelPending()
        assertFalse(gate.begin(queuedBeforeTyping, 5))
        val stale = requireNotNull(gate.reserve(5))
        assertFalse(gate.begin(stale, 6))
        val next = requireNotNull(gate.reserve(6))
        val latest = requireNotNull(gate.reserve(7))
        assertFalse(gate.begin(next, 7))
        assertTrue(gate.begin(latest, 7))
    }
}
