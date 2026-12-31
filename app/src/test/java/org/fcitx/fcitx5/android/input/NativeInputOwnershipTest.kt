// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.junit.Assert.*
import org.junit.Test

/** Simulates production coroutine dispatch and delayed UI consumption; no native or device claim. */
class NativeInputOwnershipTest {
    private class EditorQueue : CoroutineDispatcher() {
        private val pending = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { pending.addLast(block) }
        fun drain() { while (pending.isNotEmpty()) pending.removeFirst().run() }
    }

    @Test fun finishWaitsForQueuedEnglishLettersAndKeepsOnlyOneWord() = runBlocking {
        for (prefix in listOf("", "a", "ab", "abc")) {
            val editor = EditorQueue()
            var composition = prefix
            var written = ""
            for (n in prefix.length + 1..3) editor.dispatch(coroutineContext) { composition = "abc".take(n) }
            val retained = async(start = CoroutineStart.UNDISPATCHED) {
                NativeInputOwnership.finishQueuedEnglish(editor, { true }) {
                    composition.also { written += it; composition = "" }
                }
            }
            editor.drain()
            assertEquals("abc", retained.await())
            assertEquals("abc", written + composition)
        }
    }

    @Test fun editorOrRequestReplacedDuringHandoffIsNeverFinished() = runBlocking {
        val editor = EditorQueue()
        var current = true
        editor.dispatch(coroutineContext) { current = false }
        val retained = async(start = CoroutineStart.UNDISPATCHED) {
            NativeInputOwnership.finishQueuedEnglish(editor, { current }) { "new editor" }
        }
        editor.drain()
        assertNull(retained.await())
    }

    private fun commit(s: String) = FcitxEvent.CommitStringEvent(
        FcitxEvent.CommitStringEvent.Data(s, -1)
    ).also(NativeInputOwnership::capture)

    @Test fun finishingEnglishSuppressesOnlyItsOwnCallbacksEvenWhenDeliveredAfterNewKeys() = runBlocking {
        val service = Any()
        val editor = Any()
        val owner = NativeInputOwnership.Owner(service, 9, editor)
        NativeInputOwnership.inScope(owner) {
            val letters = NativeInputOwnership.finishingEnglish("abc") {
                withContext(Dispatchers.IO) {
                    listOf(commit("x"), commit("abc"), commit("ａｂｃ"),
                        FcitxEvent.ClientPreeditEvent(FormattedText(arrayOf("abc"), intArrayOf(0), 3))
                            .also(NativeInputOwnership::capture),
                        FcitxEvent.ClientPreeditEvent(FormattedText.Empty).also(NativeInputOwnership::capture))
                }
            }
            // A restored pinyin spelling or an intentional second word is a separate operation.
            assertTrue(NativeInputOwnership.accepts(commit("abc"), service, 9, editor))
            assertEquals(listOf(true, false, false, false, true),
                letters.map { NativeInputOwnership.accepts(it, service, 9, editor) })
            assertFalse(NativeInputOwnership.accepts(letters.first(), service, 9, Any()))
        }
    }

    @Test fun cancelledOrEmptyEnglishSwitchDoesNotConsumeFutureInput() = runBlocking {
        val service = Any()
        val editor = Any()
        NativeInputOwnership.inScope(NativeInputOwnership.Owner(service, 1, editor)) {
            runCatching {
                NativeInputOwnership.finishingEnglish("abc") {
                    throw kotlinx.coroutines.CancellationException()
                }
            }
            assertTrue(NativeInputOwnership.accepts(commit("abc"), service, 1, editor))
            val result = NativeInputOwnership.finishingEnglish(null) { commit("abc") }
            assertTrue(NativeInputOwnership.accepts(result, service, 1, editor))
        }
    }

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
