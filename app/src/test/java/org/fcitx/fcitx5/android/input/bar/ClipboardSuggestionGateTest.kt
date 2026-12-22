// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardSuggestionGateTest {
    @Test fun numericPhoneLinkAndAddressFields() {
        val gate = ClipboardSuggestionGate
        assertTrue(gate.matchesField(2, "验证码 918232", true))
        assertFalse(gate.matchesField(2, "南京东路 15 号", false))
        assertTrue(gate.matchesField(1, "南京东路 15 号", false))
        assertTrue(gate.matchesField(3, "+86 123-456", false))
        assertFalse(gate.matchesField(3, "https://example.org", false))
        assertTrue(gate.matchesField(17, "https://example.org", false))
        assertFalse(gate.matchesField(33, "https://example.org", false))
        assertTrue(gate.matchesField(33, "me@example.org", false))
    }

    @Test fun copyAgeSurvivesReopeningAndHonoursShorterTimeout() {
        val gate = ClipboardSuggestionGate
        assertTrue(gate.remainingMs(-1, false, 100L, 50_100L) == 10_000L)
        assertTrue(gate.remainingMs(-1, true, 100L, 15_100L) == 0L)
        assertTrue(gate.remainingMs(2, false, 100L, 1_100L) == 1000L)
        assertTrue(gate.remainingMs(0, false, 100L, 100L) == 0L)
        assertTrue(gate.remainingMs(-1, false, 100L, 50L) == 0L)
    }

    private fun allowed(session: Long = 7, revision: Long = 5, now: Long = 1000,
        enabled: Boolean = true, focused: Boolean = true, password: Boolean = false) =
        ClipboardSuggestionGate.accepts(7, session, 5, revision, 2000, now, enabled, focused, password)

    @Test fun currentOfferIsAllowedAndEachBoundaryRevokesIt() {
        assertTrue(allowed())
        assertFalse(allowed(session = 8))
        assertFalse(allowed(revision = 6))
        assertFalse(allowed(now = 2000))
        assertFalse(allowed(enabled = false))
        assertFalse(allowed(focused = false))
        assertFalse(allowed(password = true))
    }

    @Test fun unlimitedTimeoutDoesNotExpire() {
        assertTrue(ClipboardSuggestionGate.accepts(7, 7, 5, 5, null, Long.MAX_VALUE,
            true, true, false))
    }
}
