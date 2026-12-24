/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import timber.log.Timber

/**
 * Single-character candidates for the nine-key engine.
 *
 * `assets/ninekey/t9-chars.tsv` is generated from the handwriting pinyin table
 * (`char<TAB>tone-marked pinyin`, already ordered by character frequency) and stores
 * `syllable-code<TAB>char`, stable-sorted by code so the first entry for one code is the most
 * frequent character for that syllable. T4 uses it to put 我 before 我们 when the user types 96.
 */
internal class NineKeyCharacters private constructor(
    private val byCode: Map<String, List<String>>
) {

    /** Characters whose full-syllable digit code equals [code], most frequent first. */
    fun entries(code: String): List<String> = byCode[code] ?: emptyList()

    // The table pair is immutable. Publish all eight rows together so the
    // keyboard never observes a partly filled cache or waits for the worker.
    private class Rows(val source: NineKeySyllables, val entries: Map<Char, List<String>>)
    @Volatile private var rows: Rows? = null

    fun warmRows(syllables: NineKeySyllables) {
        if (rows?.source === syllables) return
        val groups = syllables.codes().groupBy { it.firstOrNull() }
        val entries = HashMap<Char, List<String>>(48)
        for (digit in '2'..'9') {
            val codes = groups[digit].orEmpty()
            fun row(letter: Char?) = NineKeySingleDigit.candidates(digit, letter, syllables, this, codes = codes)
            entries[digit] = row(null)
            for (letter in NineKeySingleDigit.lettersFor(digit)) entries[letter] = row(letter)
        }
        rows = Rows(syllables, entries)
    }

    fun initialRow(digit: Char, selected: Char?, syllables: NineKeySyllables): List<String> {
        val cached = rows
        if (cached?.source === syllables && digit in '2'..'9') {
            val key = selected?.takeIf { it in NineKeySingleDigit.lettersFor(digit) } ?: digit
            return cached.entries.getValue(key)
        }
        return NineKeySingleDigit.candidates(digit, selected, syllables, this)
    }

    companion object {
        const val VERSION = 1

        private const val ASSET = "ninekey/t9-chars.tsv"

        @Volatile
        private var loaded: NineKeyCharacters? = null

        fun current(): NineKeyCharacters? = loaded

        fun load(context: Context): NineKeyCharacters {
            loaded?.let { return it }
            synchronized(this) {
                loaded?.let { return it }
                val map = HashMap<String, MutableList<String>>()
                try {
                    context.assets.open(ASSET).bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (line.isBlank() || line.startsWith("#")) return@forEach
                            val parts = line.split('\t')
                            if (parts.size < 2) return@forEach
                            val code = parts[0].trim()
                            val char = parts[1].trim()
                            if (code.isEmpty() || char.isEmpty()) return@forEach
                            if (code.any { it !in '2'..'9' }) return@forEach
                            map.getOrPut(code) { ArrayList() }.add(char)
                        }
                    }
                } catch (e: Exception) {
                    Timber.w(e, "ninekey: character table missing or unreadable")
                }
                val table = NineKeyCharacters(map.mapValues { (_, chars) -> chars.distinct() })
                loaded = table
                return table
            }
        }

        fun forTests(entries: Map<String, List<String>>): NineKeyCharacters =
            NineKeyCharacters(entries)

        fun clearForTests() {
            loaded = null
        }
    }
}
