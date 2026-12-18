// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class ContactQueryGateTest {
    @Test fun activePrefixAcceptsOneResultEvenAfterBackspacingToSameSpelling() {
        val gate = ContactQueryGate()
        val first = requireNotNull(gate.begin(1, "li"))
        assertTrue(gate.current(first, 1))
        assertNull(gate.begin(1, "li"))
        val second = requireNotNull(gate.begin(1, "lin"))
        val last = requireNotNull(gate.begin(1, "li"))
        assertFalse(gate.current(first, 1))
        assertFalse(gate.current(second, 1))
        assertTrue(gate.current(last, 1))
        assertFalse(gate.current(last, 2))
        assertNotNull(gate.begin(2, "li"))
        gate.clear()
        assertNotNull(gate.begin(2, "li"))
    }
}
