/*
 * Copyright (C) 2026 Penguin Lexicon
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.fcitx.fcitx5.android.input.ninekey

/**
 * S3: read-only index over `assets/ninekey/t9-polyphone.tsv`.
 *
 * The asset is frozen (97 characters) and pairs each character with its readings, most frequent
 * first, e.g. `乐<TAB>le,yue,lao`. This class deliberately contains no ranking policy: the
 * ranking layer asks two questions only:
 *
 *  * is the character polyphonic at all (`isPolyphonic`), and
 *  * for a given 9-key code, which readings of the character can produce that code
 *    (`readingsForCode`).
 *
 * A character is *ambiguous on the current key* when two or more readings map to the same digits.
 * That is the only case where the keyboard cannot know which reading the user meant from the code
 * alone; the ranking layer may then use the sentence context (previous word / prediction list) to
 * decide, and penalize the candidate when the context gives no support.
 */
internal class NineKeyPolyphoneIndex private constructor(
    private val readings: Map<Char, List<String>>
) {
    val size: Int
        get() = readings.size

    fun isPolyphonic(char: Char): Boolean = (readings[char]?.size ?: 0) > 1

    fun readingsOf(char: Char): List<String> = readings[char] ?: emptyList()

    /**
     * Readings of [char] whose 9-key digits equal [code].
     *
     * [keyOf] maps a single pinyin syllable to its digit string (`"le" -> "53"`). Returning
     * `null` means "unknown syllable", which simply does not match.
     */
    fun readingsForCode(
        char: Char,
        code: String,
        keyOf: (String) -> String?
    ): List<String> {
        val all = readings[char] ?: return emptyList()
        if (all.size <= 1 || code.isEmpty()) return emptyList()
        return all.filter { reading -> keyOf(reading) == code }
    }

    /** True when more than one reading of [char] can produce [code]. */
    fun isAmbiguousOnKey(char: Char, code: String, keyOf: (String) -> String?): Boolean =
        readingsForCode(char, code, keyOf).size > 1

    companion object {
        val EMPTY = NineKeyPolyphoneIndex(emptyMap())

        private const val HEADER = '#'

        fun parse(lines: Sequence<String>): NineKeyPolyphoneIndex {
            val table = LinkedHashMap<Char, List<String>>()
            for (line in lines) {
                if (line.isEmpty() || line[0] == HEADER) continue
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.lastIndex) continue
                val head = line.substring(0, tab)
                if (head.length != 1) continue
                val char = head[0]
                val readings = line.substring(tab + 1)
                    .split(',')
                    .map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                if (readings.isEmpty()) continue
                // A character listed twice keeps the union, first occurrence order first.
                val merged = LinkedHashSet(table[char] ?: emptyList())
                merged += readings
                table[char] = merged.toList()
            }
            return NineKeyPolyphoneIndex(table)
        }

        fun parse(text: String): NineKeyPolyphoneIndex = parse(text.lineSequence())
    }
}
