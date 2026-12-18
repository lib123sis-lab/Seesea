// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.junit.Assert.*
import org.junit.Test

/** Simulates production coroutine dispatch and delayed UI consumption; no native or device claim. */
class NativeInputOwnershipTest {
    @Test fun ownerSurvivesDispatcherSwitchAndRejectsDelayedOldSession() = runBlocking {
        val service = Any()
        val editor = Any()
        val owner = NativeInputOwnership.Owner(service, 8, editor)
        val event = withContext(Dispatchers.Default) {
            NativeInputOwnership.inScope(owner) {
                withContext(Dispatchers.IO) {
                    FcitxEvent.ClientPreeditEvent(FormattedText.Empty).also(NativeInputOwnership::capture)
                }
            }
        }
        assertTrue(NativeInputOwnership.accepts(event, service, 8, editor))
        assertFalse(NativeInputOwnership.accepts(event, service, 9, editor))
        assertFalse(NativeInputOwnership.accepts(event, service, 8, Any()))
        assertFalse(NativeInputOwnership.accepts(event, Any(), 8, editor))
    }

    @Test fun unownedEventsRemainAvailableAndScopeNeverLeaks() = runBlocking {
        val service = Any()
        val editor = Any()
        val owner = NativeInputOwnership.Owner(service, 5, editor)
        val first = FcitxEvent.ClientPreeditEvent(FormattedText.Empty)
        NativeInputOwnership.inScope(owner) { NativeInputOwnership.capture(first) }
        val unowned = FcitxEvent.ClientPreeditEvent(FormattedText.Empty)
        NativeInputOwnership.capture(unowned)
        assertFalse(NativeInputOwnership.accepts(first, service, 6, editor))
        assertTrue(NativeInputOwnership.accepts(unowned, service, 6, editor))
    }

    @Test fun nestedScopesAndFailuresRestoreThePreviousOwner() = runBlocking {
        val service = Any()
        val editor = Any()
        val outer = NativeInputOwnership.Owner(service, 5, editor)
        val inner = NativeInputOwnership.Owner(service, 6, editor)
        val old = FcitxEvent.ClientPreeditEvent(FormattedText.Empty)
        val nested = FcitxEvent.ClientPreeditEvent(FormattedText.Empty)
        val after = FcitxEvent.ClientPreeditEvent(FormattedText.Empty)
        NativeInputOwnership.inScope(outer) {
            NativeInputOwnership.capture(old)
            try {
                NativeInputOwnership.inScope(inner) {
                    NativeInputOwnership.capture(nested)
                    error("synthetic failure")
                }
            } catch (_: IllegalStateException) { }
            NativeInputOwnership.capture(after)
        }
        assertTrue(NativeInputOwnership.accepts(old, service, 5, editor))
        assertFalse(NativeInputOwnership.accepts(nested, service, 5, editor))
        assertTrue(NativeInputOwnership.accepts(nested, service, 6, editor))
        assertTrue(NativeInputOwnership.accepts(after, service, 5, editor))
    }

    @Test fun operationWithoutConnectionDoesNotBelongToLaterEditor() = runBlocking {
        val service = Any()
        val event = FcitxEvent.ClientPreeditEvent(FormattedText.Empty)
        NativeInputOwnership.inScope(NativeInputOwnership.Owner(service, 5, null)) {
            NativeInputOwnership.capture(event)
        }
        assertTrue(NativeInputOwnership.accepts(event, service, 5, null))
        assertFalse(NativeInputOwnership.accepts(event, service, 5, Any()))
    }
}
