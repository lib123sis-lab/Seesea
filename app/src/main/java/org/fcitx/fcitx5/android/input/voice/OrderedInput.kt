/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeout

/** Await the result from the same serial queue as ordinary keyboard actions. */
object OrderedInput {
suspend fun <R,T> await(post: (suspend R.() -> Unit) -> Job, operation: suspend R.() -> T): T {
    val result=CompletableDeferred<T>()
    val queued=post {
        if(result.isActive) try { result.complete(operation()) }
        catch(e:Throwable) { result.completeExceptionally(e); if(e is CancellationException)throw e }
    }
    queued.invokeOnCompletion { error ->
        if(!result.isCompleted) result.completeExceptionally(error ?: IllegalStateException("输入队列未完成操作。"))
    }
    try { return withTimeout(10_000L) { result.await() } }
    catch(e:CancellationException) { result.cancel(e);queued.cancel(e);throw e }
}

}
