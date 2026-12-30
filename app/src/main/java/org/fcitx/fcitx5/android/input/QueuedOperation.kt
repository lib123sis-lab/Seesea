/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch

internal object QueuedOperation {
    /** Joining starts one lazy engine job at a time. A busy UI must not gate the next key. */
    fun consume(scope: CoroutineScope, jobs: ReceiveChannel<Job>): Job =
        scope.launch(Dispatchers.Default) { jobs.consumeEach { it.join() } }

    /** Await a separately owned queue task without losing its nonfatal exception. */
    suspend fun await(
        enqueue: (suspend () -> Unit) -> Job,
        operation: suspend () -> Unit
    ) {
        val completion = CompletableDeferred<Unit>()
        val task = enqueue {
            try {
                operation()
                completion.complete(Unit)
            } catch (e: CancellationException) {
                completion.cancel(e)
                throw e
            } catch (e: Exception) {
                completion.completeExceptionally(e)
            }
        }
        task.invokeOnCompletion { cause ->
            if (cause != null) completion.completeExceptionally(cause)
            else if (!completion.isCompleted) completion.cancel()
        }
        try {
            completion.await()
        } catch (e: CancellationException) {
            task.cancel(e)
            throw e
        }
    }
}
