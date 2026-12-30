/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class QueuedOperationTest {
    @Test fun lazyEngineJobsAdvanceInOrderEvenWhenUiIsBusy() = runBlocking {
        val engine = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val queue = Channel<Job>(Channel.UNLIMITED)
        val order = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val finished = CountDownLatch(1)
        val consumer = QueuedOperation.consume(this, queue)
        try {
            repeat(4) { i ->
                val job = engine.launch(start = CoroutineStart.LAZY) {
                    order += i
                    yield()
                    order += i + 10
                    if (i == 3) finished.countDown()
                }
                if (i == 1) job.cancel()
                queue.trySend(job).getOrThrow()
            }
            queue.close()
            // Deliberately do not pump the calling thread's runBlocking event loop.
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            consumer.join()
            assertEquals(listOf(0, 10, 2, 12, 3, 13), order)
        } finally {
            consumer.cancel()
            engine.cancel()
        }
    }

    @Test fun independentQueueFailureReachesCallerWithoutUncaughtEngineFailure() = runBlocking {
        val uncaught = mutableListOf<Throwable>()
        val engine = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined +
            CoroutineExceptionHandler { _, e -> uncaught.add(e) })
        val failure = IllegalStateException("synthetic engine initialization failure")
        try {
            val result = runCatching {
                QueuedOperation.await({ block -> engine.launch { block() } }) { throw failure }
            }
            val error = result.exceptionOrNull()
            assertEquals(failure.javaClass, error?.javaClass)
            assertEquals(failure.message, error?.message)
            // Coroutine stack-trace recovery may copy an exception and retain
            // the original as its cause; object identity is not the contract.
            assertTrue(error === failure || error?.cause === failure)
            assertTrue(uncaught.isEmpty())
        } finally { engine.cancel() }
    }

    @Test fun successfulOperationIsFinishedBeforeCallerContinues() = runBlocking {
        val engine = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val order = mutableListOf<String>()
        try {
            QueuedOperation.await({ block -> engine.launch { block() } }) {
                yield(); order.add("engine")
            }
            order.add("caller")
            assertEquals(listOf("engine", "caller"), order)
        } finally { engine.cancel() }
    }

    @Test fun cancellingCallerCancelsItsQueuedTask() = runBlocking {
        val engine = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var task: Job? = null
        val started = CompletableDeferred<Unit>()
        try {
            val caller = launch(start = CoroutineStart.UNDISPATCHED) {
                QueuedOperation.await({ block -> engine.launch { block() }.also { task = it } }) {
                    started.complete(Unit); awaitCancellation()
                }
            }
            started.await(); caller.cancelAndJoin()
            assertTrue(task!!.isCancelled)
        } finally { engine.cancel() }
    }

    @Test fun rejectedQueueCannotLeaveCallerWaitingForever() = runBlocking {
        var ran = false
        val result = runCatching {
            withTimeout(1000) {
                QueuedOperation.await({ Job().apply { cancel() } }) { ran = true }
            }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertFalse(result.exceptionOrNull() is TimeoutCancellationException)
        assertFalse(ran)
    }
}
