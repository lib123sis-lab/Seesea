// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Leave the first spelling burst CPU time before warming the optional ONNX reranker. */
internal class FirstSpellingWindow {
    @Volatile private var lastInput = 0L

    private val required = kotlinx.coroutines.CompletableDeferred<Unit>()

    fun onInput(now: Long) {
        lastInput = now
        if (!required.isCompleted) required.complete(Unit)
    }

    fun onEngineReady() { required.complete(Unit) }

    // When the small indexes already took a whole startup window, give
    // the native engine one more window before competing for CPU and disk.
    fun coreBudget(primaryMillis: Long): Long {
        val window = 650L
        return if (primaryMillis >= window) 2 * window else window
    }

    /** Suspend only the optional loader. No editor or engine call ever waits here. */
    suspend fun waitForCore(maxWaitMs: Long): Boolean = required.isCompleted ||
        kotlinx.coroutines.withTimeoutOrNull(maxWaitMs) { required.await() } != null

    // Give an active spelling burst one short quiet window. All secondary
    // stages share the same deadline so a long burst cannot starve them.
    fun secondaryDelay(ready: Long, now: Long): Long {
        val last = lastInput
        if (last == 0L) return 0L
        return minOf(300L - (now - last), 1_500L - (now - ready)).coerceAtLeast(0L)
    }

    // Defer clearing small live query caches until a quiet gap. Critical pressure
    // bypasses this path and repeated input must not restart the deadline.
    fun afterTrimDelay(firstRequest: Long, now: Long): Long {
        val last = lastInput
        if (last == 0L) return 0L
        return minOf(350L - (now - last), 2_000L - (now - firstRequest)).coerceAtLeast(0L)
    }

    fun remaining(ready: Long, now: Long): Long {
        // Process warm-up can precede the first visible editor. Avoid starting
        // the neural reranker during binding, then use the actual key cadence.
        val last = lastInput
        if (last == 0L) return (2_000L - (now - ready)).coerceAtLeast(0L)
        val idle = now - maxOf(ready, last)
        // A continuously typing user still gets the neural model in this session.
        return minOf(900L - idle, 5_000L - (now - ready)).coerceAtLeast(0L)
    }
}
