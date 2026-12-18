/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import timber.log.Timber

/**
 * Syllable inventory used by the nine-key DP segmenter.
 *
 * The table is generated at build time from `t9-index.txt` and the pinyin inventory:
 * `assets/ninekey/t9-syllables.tsv` holds `syllable<TAB>code<TAB>frequency`, sorted by code.
 * A syllable may share its code with several others (`64` = ni/mi/...), so [entries] keeps every
 * candidate for one code in descending frequency order.
 */
internal class NineKeySyllables constructor(
    private val byCode: Map<String, List<Entry>>
) {

    data class Entry(val syllable: String, val code: String, val frequency: Int)

    private val maxCodeLength: Int = byCode.keys.maxOfOrNull { it.length } ?: 0

    /** Sum of every shipped syllable frequency, used to normalise DP path scores. */
    val totalFrequency: Int = byCode.values.sumOf { entries -> entries.sumOf { it.frequency } }

    /** Syllables whose digit code equals [code], highest frequency first. */
    fun entries(code: String): List<Entry> = byCode[code] ?: emptyList()

    /** Every digit code in the table; T2 needs the syllables starting with one key's digit. */
    fun codes(): Set<String> = byCode.keys

    /** Longest digit code in the table; the segmenter never probes longer substrings. */
    fun maxCodeLength(): Int = maxCodeLength

    companion object {
        /** Bumped whenever the shipped table is regenerated. */
        const val VERSION = 1

        private const val ASSET = "ninekey/t9-syllables.tsv"

        @Volatile
        private var loaded: NineKeySyllables? = null

        /** Table loaded by [NineKeyLexicon.prewarm] or by the first digit, or null. */
        fun current(): NineKeySyllables? = loaded

        /** Parse the asset once per process; a missing/corrupted asset degrades to an empty table. */
        fun load(context: Context): NineKeySyllables {
            loaded?.let { return it }
            synchronized(this) {
                loaded?.let { return it }
                val map = HashMap<String, MutableList<Entry>>()
                try {
                    context.assets.open(ASSET).bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (line.isBlank() || line.startsWith("#")) return@forEach
                            val parts = line.split('\t')
                            if (parts.size < 2) return@forEach
                            val syllable = parts[0].trim()
                            val code = parts[1].trim()
                            if (syllable.isEmpty() || code.isEmpty()) return@forEach
                            if (code.any { it !in '2'..'9' }) return@forEach
                            val frequency = parts.getOrNull(2)?.toIntOrNull() ?: 1
                            map.getOrPut(code) { ArrayList() }
                                .add(Entry(syllable, code, frequency.coerceAtLeast(1)))
                        }
                    }
                } catch (e: Exception) {
                    Timber.w(e, "ninekey: syllable table missing or unreadable")
                }
                val table = NineKeySyllables(map.mapValues { (_, entries) ->
                    entries.sortedByDescending { it.frequency }
                })
                loaded = table
                return table
            }
        }

        /** Build a table from explicit entries; used by unit tests. */
        fun forTests(entries: List<Entry>): NineKeySyllables =
            NineKeySyllables(entries.groupBy { it.code })

        /** Reset the process-wide table; tests only. */
        fun clearForTests() {
            loaded = null
        }
    }
}
