/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

/**
 * S4: per-feature error budget with a bounded sliding window.
 *
 * A feature that fails transiently is fine; a feature that fails a fifth of the time is not.
 * The budget needs two things to be useful and cheap: a fixed-size window (no unbounded history)
 * and a minimum sample count so a single cold-start failure does not trip the alarm.
 */
object ErrorBudget {
    const val MIN_SAMPLES = 20
    const val MAX_FAILURE_RATE = 0.2
    private const val WINDOW = 64

    private class Window {
        val results = BooleanArray(WINDOW)
        var cursor = 0
        var size = 0

        fun add(success: Boolean) {
            results[cursor] = success
            cursor = (cursor + 1) % WINDOW
            if (size < WINDOW) size++
        }

        fun failures(): Int {
            var count = 0
            for (index in 0 until size) if (!results[index]) count++
            return count
        }
    }

    private val windows = java.util.concurrent.ConcurrentHashMap<String, Window>()

    fun record(key: String, success: Boolean) {
        synchronized(windows) {
            windows.getOrPut(key) { Window() }.add(success)
        }
    }

    fun samples(key: String): Int = synchronized(windows) { windows[key]?.size ?: 0 }

    fun failureRate(key: String): Double = synchronized(windows) {
        val window = windows[key] ?: return 0.0
        if (window.size == 0) 0.0 else window.failures().toDouble() / window.size
    }

    /** True only once the window has enough samples and the failure rate crosses the budget. */
    fun exceeded(key: String): Boolean =
        samples(key) >= MIN_SAMPLES && failureRate(key) > MAX_FAILURE_RATE

    /** Feature key -> failure rate, for diagnostics exports. */
    fun summary(): Map<String, Double> = synchronized(windows) {
        windows.mapValues { (_, window) ->
            if (window.size == 0) 0.0 else window.failures().toDouble() / window.size
        }
    }

    fun reset() {
        synchronized(windows) { windows.clear() }
    }
}
