// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.fcitx.fcitx5.android.data.translation.HyWorkers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DictationAttemptTest {
    @Test fun grammarCanFinishDuringTeardownButNeitherModelLegStartsEarly() = runBlocking {
        var now = 0L
        val released = CompletableDeferred<Unit>()
        val attempt = DictationAttempt(DictationSegments()) { now }
        attempt.voiceRelease = released
        val inference = async(start = CoroutineStart.UNDISPATCHED) { attempt.mayInfer() }
        assertFalse(inference.isCompleted)
        val english = requireNotNull(DictationPhrases.translate("请帮我核对一下合同。", true))
        assertEquals("请帮我核对合同。", DictationPhrases.translate(english, false))
        assertFalse(inference.isCompleted)
        now += 1_500
        released.complete(Unit)
        assertTrue(inference.await())
        assertTrue(attempt.mayInfer())
        assertEquals(178_500L, attempt.remainingMs())
    }

    @Test fun cancellationAndTimeoutDuringTeardownDoNotStartInference() = runBlocking {
        var now = 0L
        val released = CompletableDeferred<Unit>()
        fun attempt() = DictationAttempt(DictationSegments()) { now }.also { it.voiceRelease = released }
        var entered = 0
        val first = async(start = CoroutineStart.UNDISPATCHED) { if (attempt().mayInfer()) entered++ }
        first.cancelAndJoin()
        assertTrue(released.isActive)
        val retry = async(start = CoroutineStart.UNDISPATCHED) { if (attempt().mayInfer()) entered++ }
        now += 180_001
        released.complete(Unit)
        retry.await()
        assertEquals(0, entered)
    }

    @Test fun bindingAndBothLegsShareOneDeadline() {
        var now = 100L
        val attempt = DictationAttempt(DictationSegments()) { now }
        assertEquals(180_000L, attempt.remainingMs())
        now += 40_000L
        assertEquals(140_000L, attempt.remainingMs())
        now += 130_000L
        assertEquals(10_000L, attempt.remainingMs())
        now += 10_001L
        assertEquals(0L, attempt.remainingMs())
        assertFalse(attempt.retryPlain())
    }

    @Test fun oneRejectedBatchDisablesMoreSpeculativeWork() {
        val memory = DictationSegments()
        val first = DictationAttempt(memory) { 0L }
        assertTrue(first.mayBatch("a"))
        memory.checked["a1"] = "verified"
        first.rejectBatch("a")
        assertFalse(first.mayBatch("b"))
        assertFalse(first.retryPlain())
        val retry = DictationAttempt(memory) { 100L }
        assertFalse(retry.mayBatch("a"))
        assertTrue(retry.mayBatch("b"))
        assertEquals("verified", retry.segments.checked["a1"])
        assertTrue(retry.retryPlain())
        assertFalse(retry.retryPlain())
        memory.clear()
        assertTrue(memory.mayBatch("a"))
        assertTrue(memory.checked.isEmpty())
    }

    @Test fun keepSmallBoundedMemoryAndReduceWorkersUnderPressure() {
        val memory = DictationSegments()
        repeat(80) { memory.checked["$it"] = "ok" }
        assertEquals(24, memory.checked.size)
        assertNull(memory.checked["1"])
        assertEquals(3, HyWorkers.count(16, true))
        assertEquals(3, HyWorkers.count(4, false))
        assertEquals(4, HyWorkers.count(6, false))
        assertEquals(5, HyWorkers.count(8, false))
        assertEquals(5, HyWorkers.count(16, false))
    }
}
