// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeout

/** One visible utterance. Retain only checked segments and batching decisions across a
 * manual retry. The service, native model and user KV can all be released in between. */
internal class DictationSegments {
    private val rejected = mutableSetOf<String>()
    val checked = object : LinkedHashMap<String, String>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 24
    }

    fun mayBatch(prompt: String) = prompt !in rejected && rejected.size < 8

    fun reject(prompt: String) {
        if (rejected.size < 8) rejected.add(prompt)
    }

    fun clear() {
        rejected.clear()
        checked.clear()
    }
}

/** A user-initiated attempt includes both directions, binding, verification, fallback and
 * all segments. Neither a new coroutine nor a new prompt starts another timeout. */
internal class DictationAttempt(
    val segments: DictationSegments,
    private val now: () -> Long
) {
    private val start = now()
    private var rejectedBatches = 0
    private var repeated = false
    var voiceRelease: Deferred<Unit>? = null
    var original = ""
    var preferPlain = false

    fun remainingMs() = (180_000L - (now() - start)).coerceIn(0L, 180_000L)

    /** No Binder connection, model load or residency claim before the previous model
     * is released. A canceled waiter never cancels teardown or wakes up on a late signal. */
    suspend fun mayInfer(): Boolean {
        val budget = remainingMs()
        if (budget == 0L) return false
        val released = voiceRelease ?: return true
        withTimeout(budget) { released.await() }
        voiceRelease = null
        return remainingMs() > 0L
    }

    fun mayBatch(prompt: String) = rejectedBatches == 0 && segments.mayBatch(prompt)

    fun rejectBatch(prompt: String) {
        rejectedBatches++
        segments.reject(prompt)
    }

    // At most one automatic alternate prompt for the entire two-leg request. Never
    // start a further automatic pass after the original segments had to be retried.
    fun retryPlain(): Boolean {
        if (repeated || rejectedBatches > 0 || remainingMs() == 0L) return false
        repeated = true
        return true
    }
}
