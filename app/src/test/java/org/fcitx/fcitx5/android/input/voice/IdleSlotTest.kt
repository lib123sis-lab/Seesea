// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class IdleSlotTest {
    @Test fun expiryNeverTakesACheckedOutOrNewerModel() {
        val slot = IdleSlot<String>()
        val first = slot.claim().first
        assertTrue(slot.offer(first, "model"))
        val (second, model) = slot.claim()
        assertEquals("model", model)
        assertFalse(slot.offer(first, "late"))
        assertTrue(slot.offer(second, "new"))
        assertNull(slot.expire(first))
        assertEquals("new", slot.expire(second))
        assertNull(slot.expire(second))
    }

    @Test fun trimInvalidatesLateShutdown() {
        val slot = IdleSlot<String>()
        val lease = slot.claim().first
        slot.claim()
        assertFalse(slot.offer(lease, "late"))
    }
}
