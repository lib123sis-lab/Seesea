// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.data.lm.WordBigramProvider

internal object AdaptiveCorrection {
    data class Hit(val word: String, val target: String, val score: Int, val edits: Int,
                   val substitutions: List<Int>, val strong: Boolean, val abbreviated: Boolean,
                   val contextBackup: Boolean = false, val missingCityOnset: Boolean = false)

    private val index = CorrectionIndex()
    internal fun ready() = index.current != null
    private const val PREFS = "local_typing_slips"

    internal fun accidentalEcho(code: String, leader: String, word: String, reading: String?): Boolean {
        if (reading == null || code.length != reading.length + 1 || leader.length < 2 ||
            word != leader + leader.last() || leader[leader.lastIndex-1] == leader.last()) return false
        return (1..code.lastIndex).any { code[it] == code[it-1] && code.removeRange(it,it+1) == reading }
    }

    // Some editors include the current composing spelling in the cursor window.
    // Trim it before bounding the context so long spellings cannot hide a cue.
    fun previousContext(text: String?): String? = text
        ?.substringAfterLast('\n')?.substringAfterLast('\r')
        ?.trimEnd { it == ' ' || it == '\'' || it in 'a'..'z' || it in 'A'..'Z' }
        ?.takeLast(12)?.ifBlank { null }

    fun install(rows: List<String>) {
        var table: CorrectionSearch? = null
        try {
            table = CorrectionSearch(rows.asSequence()) { WordBigramProvider.get()?.takeIf { it.isLoaded } }
        } finally {
            index.publish(table)
        }
    }

    fun suggest(code: String, weights: (Int, Char) -> Int, previous: String?,
                policy: CorrectionPolicy = CorrectionPolicy(), checkActive: () -> Unit = {}): List<Hit> =
        index.current?.find(code, weights, previous, policy, checkActive).orEmpty()

    internal fun immediateLocation(code: String, policy: CorrectionPolicy) =
        if (code.length in 11..30 && code.endsWith("ma")) index.current?.immediateLocation(code, policy) else null

    internal fun delayMillis(length: Int, nine: Boolean, pending: Boolean = false): Long = when {
        nine -> if (length >= 12) 32L else 60L
        pending && length >= 12 -> 16L
        pending && length >= 8 -> 24L
        length < 6 -> 80L
        length < 12 -> 45L
        else -> 24L
    }

    // Only speculative corrections share this quiet period. Local candidates,
    // native key dispatch and preedit drawing never wait for it.
    internal fun quietPeriod(length: Int, gapMs: Long): Long = when {
        length < 12 || gapMs !in 1L..110L -> 0L
        else -> (gapMs + 20L).coerceIn(84L, 116L)
    }

    /** Capture touch evidence while it belongs to this edit. Only a surviving query reads preferences. */
    fun schedule(
        scope: CoroutineScope, context: Context, code: String, previous: String?,
        personal: Boolean, policy: CorrectionPolicy, nine: Boolean, pending: Boolean = false, quietMs: Long = 0L,
        publish: (List<Hit>) -> Unit,
    ): Job {
        val touch = if (personal) KeyTouchEvidence.weights(code) else null
        return scope.launch {
            delay(maxOf(quietMs, delayMillis(code.length, nine, pending)))
            val table = index.await()
            ensureActive()
            if (table == null) {
                publish(emptyList())
                return@launch
            }
            val hits = withContext(Dispatchers.Default) {
                val prefs by lazy(LazyThreadSafetyMode.NONE) {
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                }
                val today = System.currentTimeMillis() / 86400000L
                val weights = queryWeights(code, touch) { key ->
                    effective(prefs.getInt(key, 0), prefs.getLong("day_$key", today), today)
                }
                table.find(code, weights, previous, policy) { ensureActive() }
            }
            ensureActive()
            publish(hits)
        }
    }

    /** Never cache touch positions or learned counters beyond one search. */
    internal fun queryWeights(
        code: String, touch: ((Int, Char) -> Int)?, count: (String) -> Int,
    ): (Int, Char) -> Int {
        if (touch == null) return { _, _ -> 0 }
        val pairs = HashMap<Int, Int>()
        return { i, target ->
            val source = code[i]
            val pair = (source.code shl 16) or target.code
            touch(i, target) + pairs.getOrPut(pair) { preference(count("$source$target")) }
        }
    }

    // Old counters predate timestamps. Retain their bounded weight until reconfirmed.
    internal fun effective(count: Int, day: Long?, today: Long): Int {
        if (day == null) return count.coerceIn(0,5)
        val age = (today - day).coerceIn(0L,150L)
        return (count - (age / 30L).toInt()).coerceIn(0,5)
    }

    fun preference(count: Int) = ((count - 1) * 3).coerceIn(0, 12)

    fun learn(context: Context, code: String, hit: Hit) {
        if (hit.substitutions.isEmpty() || !CorrectionPolicy.read(context).near) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for (pair in hit.substitutions.distinctBy { code[it / 128] to it % 128 }) {
            val a = code[pair / 128]
            val b = (pair % 128).toChar()
            if (a == b || (a.isDigit() != b.isDigit())) continue
            val key = "$a$b"
            val today = System.currentTimeMillis() / 86400000L
            val count = effective(prefs.getInt(key,0),prefs.getLong("day_$key",today),today)
            editor.putInt(key,(count+1).coerceAtMost(5)).putLong("day_$key",today)
        }
        editor.apply()
    }
}
