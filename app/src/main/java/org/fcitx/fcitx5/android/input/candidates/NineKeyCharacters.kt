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
