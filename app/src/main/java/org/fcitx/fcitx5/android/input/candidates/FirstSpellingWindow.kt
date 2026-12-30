// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Leave the first spelling burst CPU time before warming the optional ONNX reranker. */
internal class FirstSpellingWindow {
    @Volatile private var lastInput = 0L

    fun onInput(now: Long) { lastInput = now }

    // Give an active spelling burst one short quiet window. All secondary
    // stages share the same deadline so a long burst cannot starve them.
    fun secondaryDelay(ready: Long, now: Long): Long {
        val last = lastInput
        if (last == 0L) return 0L
        return minOf(300L - (now - last), 1_500L - (now - ready)).coerceAtLeast(0L)
    }

    fun remaining(ready: Long, now: Long): Long {
        val idle = now - maxOf(ready, lastInput)
        // A continuously typing user still gets the neural model in this session.
        return minOf(900L - idle, 5_000L - (now - ready)).coerceAtLeast(0L)
    }
}
