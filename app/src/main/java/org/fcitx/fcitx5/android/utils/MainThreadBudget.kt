/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import org.fcitx.fcitx5.android.BuildConfig
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * S6: cheap main-thread budget accounting for the paths that must finish inside one frame.
 *
 * Nothing here blocks, allocates per call beyond a map lookup, or touches disk: callers wrap a
 * hot section with [record] and the object keeps a per-label count of how many times the section
 * exceeded [THRESHOLD_MS]. Over-budget calls are logged only in debug builds so release typing
 * never pays for logging.
 */
object MainThreadBudget {
    const val THRESHOLD_MS = 16L

    class Counter {
        val calls = AtomicLong()
        val overBudget = AtomicLong()
        val worstMs = AtomicLong()
    }

    private val counters = ConcurrentHashMap<String, Counter>()

    /** Whether this duration should be counted as an over-budget frame. */
    fun isOverBudget(durationMs: Long): Boolean = durationMs > THRESHOLD_MS

    /** Records an already measured section; safe from any thread. */
    fun record(label: String, durationNanos: Long) {
        val durationMs = durationNanos / 1_000_000L
        val counter = counters.getOrPut(label) { Counter() }
        counter.calls.incrementAndGet()
        counter.worstMs.accumulateAndGet(durationMs) { previous, next -> if (previous > next) previous else next }
        if (!isOverBudget(durationMs)) return
        counter.overBudget.incrementAndGet()
        if (BuildConfig.DEBUG) {
            Timber.d("main-thread budget: %s took %d ms", label, durationMs)
        }
    }

    /** Snapshot used by diagnostics or tests; returns label -> (calls, overBudget, worstMs). */
    fun snapshot(): Map<String, LongArray> = counters.mapValues { (_, counter) ->
        longArrayOf(counter.calls.get(), counter.overBudget.get(), counter.worstMs.get())
    }

    fun reset() {
        counters.clear()
    }
}
