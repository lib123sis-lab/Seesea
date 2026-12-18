/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import androidx.core.content.edit

/** Explicit per-reading choices, shared by both candidate surfaces and My Dictionary. */
internal object PinnedCandidates {
    private const val KEY_PINNED = "nine_key_pinned_candidates"

    @Volatile
    private var cachedRaw: String? = null

    @Volatile
    private var cached: Map<String, List<String>> = emptyMap()

    fun words(context: Context, code: String): List<String> {
        if (code.isEmpty()) return emptyList()
        return current(context)[normalize(code)].orEmpty()
    }

    fun isPinned(context: Context, code: String, word: String): Boolean =
        word.isNotEmpty() && word in words(context, code)

    @Synchronized
    fun snapshot(context: Context): Map<String, List<String>> = current(context).toMap()

    /** Never toggle a stale row back on, even if it was already removed from the keyboard. */
    @Synchronized
    fun unpin(context: Context, code: String, word: String): Boolean {
        val before = current(context)
        val words = before[code] ?: return false
        if (word !in words) return false
        val updated = before.toMutableMap()
        val remaining = words - word
        if (remaining.isEmpty()) updated.remove(code) else updated[code] = remaining
        val raw = encode(updated)
        if (!prefs(context).edit().putString(KEY_PINNED, raw).commit()) {
            prefs(context).edit().putString(KEY_PINNED, encode(before)).commit()
            return false
        }
        cached = updated
        cachedRaw = raw
        return true
    }

    fun normalize(code: String) = code.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == 'ü' }

    @Synchronized
    fun pinFirst(context: Context, code: String, word: String) {
        val key = normalize(code)
        if (key.isEmpty() || word.isBlank()) return
        val all = current(context).toMutableMap()
        all[key] = listOf(word) + (all[key].orEmpty() - word)
        write(context, all)
    }

    @Synchronized
    fun forget(context: Context, word: String) {
        val before = current(context)
        if (before.values.none { word in it }) return
        write(context, before.mapValues { it.value - word }.filterValues { it.isNotEmpty() })
    }

    /** Stable partition: pinned words first (in their stored order), then the rest. */
    fun order(context: Context, code: String, candidates: List<String>): List<String> {
        val pinned = words(context, code)
        if (pinned.isEmpty() || candidates.isEmpty()) return candidates
        val wanted = pinned.toHashSet()
        val first = ArrayList<String>(candidates.size)
        val rest = ArrayList<String>(candidates.size)
        for (word in candidates) {
            if (word in wanted) first += word else rest += word
        }
        if (first.isEmpty()) return candidates
        // Keep the stored pin order rather than the candidate order.
        val ordered = ArrayList<String>(first.size)
        pinned.forEach { word ->
            if (word in first && word !in ordered) ordered += word
        }
        first.forEach { if (it !in ordered) ordered += it }
        return ordered + rest
    }

    private fun current(context: Context): Map<String, List<String>> {
        val raw = prefs(context).getString(KEY_PINNED, null).orEmpty()
        if (raw == cachedRaw) return cached
        val parsed = decode(raw)
        cached = parsed
        cachedRaw = raw
        return parsed
    }

    private fun write(context: Context, all: Map<String, List<String>>) {
        val raw = encode(all)
        cached = all
        cachedRaw = raw
        prefs(context).edit { putString(KEY_PINNED, raw) }
    }

    private fun encode(all: Map<String, List<String>>): String = buildString {
        all.forEach { (code, words) ->
            if (words.isEmpty()) return@forEach
            if (isNotEmpty()) append('\n')
            append(code)
            words.forEach { word ->
                append('\t').append(word.replace('\n', ' ').replace('\t', ' '))
            }
        }
    }

    private fun decode(raw: String): Map<String, List<String>> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, List<String>>()
        raw.lineSequence().forEach { line ->
            val parts = line.split('\t')
            val code = parts.firstOrNull()?.takeIf { it.isNotEmpty() } ?: return@forEach
            val words = parts.drop(1).filter { it.isNotEmpty() }
            val key = normalize(code)
            if (key.isNotEmpty() && words.isNotEmpty()) out[key] = (out[key].orEmpty() + words).distinct()
        }
        return out
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences("input-tools", Context.MODE_PRIVATE)
}
