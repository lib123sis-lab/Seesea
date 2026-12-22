// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import kotlin.math.abs
import kotlin.math.roundToInt

/** Input-session hint only. Never changes the key hit-test or stores raw coordinates. */
internal object KeyTouchEvidence {
    internal const val TTL_MS = 8_000L
    private val none: (Int, Char) -> Int = { _, _ -> 0 }
    private data class Tap(val key: Char, val scores: Map<Char, Int>, val time: Long)
    private val history = ArrayDeque<Tap>()
    private var owner: Long? = null

    // Distances are relative to the actual size and position of the other key.
    // Center taps have zero uncertainty. At a shared edge the other key gets 18.
    internal fun score(x: Float, y: Float, width: Float, height: Float,
                       otherX: Float, otherY: Float, otherWidth: Float, otherHeight: Float): Int {
        if (width <= 0 || height <= 0 || otherWidth <= 0 || otherHeight <= 0) return 0
        val edge = maxOf(abs(x / width - .5f), abs(y / height - .5f))
        if (edge < .22f || edge > .75f) return 0
        val dx = (x - otherX) / otherWidth - .5f
        val dy = (y - otherY) / otherHeight - .5f
        val distance = dx * dx + dy * dy
        if (distance >= .64f || !distance.isFinite()) return 0
        return (18f * ((edge - .22f) / .28f).coerceIn(0f, 1f) *
            ((.64f - distance) / .39f).coerceIn(0f, 1f)).roundToInt()
    }

    private fun now() = System.nanoTime() / 1_000_000L

    @Synchronized fun clear() {
        history.clear()
        owner = null
    }

    @Synchronized internal fun record(session: Long, key: Char, scores: Map<Char, Int>, time: Long = now()) {
        if (owner != session) clear()
        owner = session
        while (history.isNotEmpty() && (history.size >= 64 || time - history.first().time > TTL_MS))
            history.removeFirst()
        history.addLast(Tap(key, scores.toMap(), time))
    }

    fun weights(code: String): (Int, Char) -> Int = snapshot(code, now())

    @Synchronized internal fun snapshot(code: String, time: Long): (Int, Char) -> Int {
        val start = history.size - code.length
        if (code.isEmpty() || start < 0 || time - history[start].time !in 0..TTL_MS) return none
        // Never apply a partial trace after editing, a paste or an untracked tap.
        if (code.indices.any { history[start + it].key != code[it] }) return none
        val scores = Array(code.length) { history[start + it].scores }
        // Cadence applies only inside this exact composition, never across edits.
        val fast = BooleanArray(code.length) { i ->
            i > 0 && history[start + i].time - history[start + i - 1].time in 35L..145L
        }
        return { position, replacement ->
            val base = scores.getOrNull(position)?.get(replacement) ?: 0
            if (base in 8..17 && fast[position]) minOf(18, base + 2) else base
        }
    }
}
