/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import org.json.JSONObject

/**
 * Phoneme-level ASR hotwords adapted from the `asr-hotword` idea: instead of relying on the
 * recognizer's BPE hotword list, we compare the recognized characters' syllables with a curated
 * table and boost (or blacklist) the spans that match.
 *
 * The table lives in `assets/voice/asr-hotwords.tsv` with one row per word:
 *
 * ```
 * word<TAB>syllable syllable ...<TAB>weight
 * ```
 *
 * The third column is the boost weight; a negative weight marks a blacklisted word (it must never
 * be suggested or rewritten to). Matching is done on the recognized characters with an edit
 * distance of at most one character, so "尼好" is still a homophone slip of "你好" and gets
 * rewritten, while "泥嚎" differs in two places and must not match at all.
 *
 * The matcher itself is Android-free: [parse] takes a `syllablesOf` lookup, which keeps it unit
 * testable on the JVM. [load] reads the bundled table plus `pronunciations-v2.json` once.
 */
internal class AsrHotwords private constructor(
    private val entries: List<Entry>,
    private val syllablesOf: (Char) -> String?,
) {

    data class Entry(
        val word: String,
        val syllables: List<String>,
        val weight: Float,
    ) {
        val blacklisted: Boolean get() = weight < 0f
        val length: Int get() = word.length
    }

    data class Hit(
        /** Inclusive start index in the recognized text. */
        val start: Int,
        /** Exclusive end index in the recognized text. */
        val end: Int,
        val word: String,
        val weight: Float,
        val exact: Boolean,
    ) {
        val boost: Float get() = if (exact) weight else weight * NEAR_MISS_SCALE
        val blacklisted: Boolean get() = weight < 0f
    }

    fun isEmpty(): Boolean = entries.isEmpty()

    /**
     * All matches in [text], strongest first. Overlapping matches are kept: the caller decides
     * whether it wants a rewrite ([rewrite]) or a score ([boost]).
     */
    fun hits(text: String): List<Hit> {
        if (entries.isEmpty() || text.isEmpty()) return emptyList()
        val syllables = arrayOfNulls<String>(text.length)
        for (index in text.indices) syllables[index] = syllablesOf(text[index])
        val out = ArrayList<Hit>()
        for (entry in entries) {
            val length = entry.length
            if (length == 0 || length > text.length) continue
            var start = 0
            while (start + length <= text.length) {
                val distance = if (text.regionMatches(start, entry.word, 0, length)) {
                    0
                } else if (entry.blacklisted) {
                    -1
                } else {
                    nearMissDistance(text, syllables, start, length, entry.word)
                }
                if (distance == 0) {
                    out += Hit(start, start + length, entry.word, entry.weight, exact = true)
                    start += length
                    continue
                }
                if (distance == 1) {
                    out += Hit(start, start + length, entry.word, entry.weight, exact = false)
                }
                start++
            }
        }
        out.sortWith(HIT_ORDER)
        return out
    }

    /**
     * Non-overlapping rewrite using the strongest positive matches. When [text] already equals the
     * hotword the span is left alone. Returns [text] when nothing changes.
     */
    fun rewrite(text: String): String {
        if (text.isEmpty()) return text
        val hits = hits(text).filter { !it.blacklisted && !it.exact }
        if (hits.isEmpty()) return text
        val accepted = ArrayList<Hit>(hits.size)
        for (hit in hits) {
            if (accepted.none { it.start < hit.end && hit.start < it.end }) accepted += hit
        }
        if (accepted.isEmpty()) return text
        accepted.sortBy { it.start }
        val builder = StringBuilder(text.length)
        var cursor = 0
        for (hit in accepted) {
            if (hit.start < cursor) continue
            builder.append(text, cursor, hit.start)
            builder.append(hit.word)
            cursor = hit.end
        }
        builder.append(text, cursor, text.length)
        return builder.toString()
    }

    /** Sum of positive boosts inside [text], with blacklisted spans subtracted. */
    fun boost(text: String): Float {
        if (text.isEmpty()) return 0f
        var total = 0f
        for (hit in hits(text)) total += hit.boost
        return total
    }

    /** True when any positive hotword exists in [text]. */
    fun containsWord(text: String): Boolean = hits(text).any { !it.blacklisted }

    /**
     * Differing characters between [text] and [word] inside the span, capped at one. At least one
     * of the two characters must be a substitution of the other, so an unreadable span (a
     * character without a pronunciation) is never a near miss. The distance is counted on
     * characters, not syllables: two homophone characters (`尼好` -> `你好`) are one slip, while
     * two different characters (`泥嚎` -> `你好`) are two and must not match.
     */
    private fun nearMissDistance(
        text: String,
        input: Array<String?>,
        start: Int,
        length: Int,
        word: String,
    ): Int {
        var distance = 0
        for (index in 0 until length) {
            if (input[start + index] == null) return Int.MAX_VALUE
            if (text[start + index] != word[index] && ++distance > 1) return Int.MAX_VALUE
        }
        return distance
    }

    companion object {
        private const val ASSET = "voice/asr-hotwords.tsv"
        private const val PRONUNCIATIONS = "voice/pronunciations-v2.json"
        private const val NEAR_MISS_SCALE = 0.5f
        private const val MAX_ENTRIES = 4_096

        private val HIT_ORDER: Comparator<Hit> = compareByDescending<Hit> { it.boost }
            .thenBy { it.start }

        @Volatile
        private var cached: AsrHotwords? = null

        @Volatile
        private var attempted = false

        /** Loads the bundled table + pronunciation index once; returns null when unavailable. */
        fun load(context: Context): AsrHotwords? {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                if (attempted) return null
                attempted = true
                cached = runCatching {
                    val pronunciations = loadPronunciations(context)
                    val lines = context.assets.open(ASSET).bufferedReader().useLines { sequence ->
                        sequence.toList()
                    }
                    parse(lines) { char -> pronunciations[char] }
                }.getOrNull()
                return cached
            }
        }

        fun release() {
            synchronized(this) {
                cached = null
                attempted = false
            }
        }

        /** Pure parser used by tests and by [load]. Malformed rows are skipped. */
        internal fun parse(
            lines: List<String>,
            syllablesOf: (Char) -> String?,
        ): AsrHotwords {
            val entries = ArrayList<Entry>(lines.size)
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val columns = line.split('\t')
                if (columns.size < 3) continue
                val word = columns[0].trim()
                if (word.isEmpty()) continue
                val syllables = columns[1].trim().split(Regex("\\s+"))
                    .filter { it.isNotEmpty() }
                if (syllables.size != word.length) continue
                val weight = columns[2].trim().toFloatOrNull() ?: continue
                if (weight == 0f) continue
                entries += Entry(word, syllables, weight)
                if (entries.size >= MAX_ENTRIES) break
            }
            return AsrHotwords(entries, syllablesOf)
        }

        private fun loadPronunciations(context: Context): Map<Char, String> {
            val json = context.assets.open(PRONUNCIATIONS).bufferedReader().use { it.readText() }
            val root = JSONObject(json)
            val out = HashMap<Char, String>(root.length().coerceAtLeast(16))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.length != 1) continue
                val readings = root.optJSONArray(key) ?: continue
                if (readings.length() == 0) continue
                val syllable = readings.optString(0, "").trim()
                if (syllable.isNotEmpty()) out[key[0]] = syllable.lowercase()
            }
            return out
        }
    }
}
