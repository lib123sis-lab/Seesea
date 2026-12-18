/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.data.lexicon.hotword

/**
 * Parser for the `words.tsv` payload of a `hotword-pack/v1` archive.
 *
 * Format: one entry per line, four tab separated columns
 * `word<TAB>pinyin<TAB>weight<TAB>category`. `#` starts a comment line, blank lines are
 * ignored. The parser is strict on purpose: a pack either parses completely or is rejected, so a
 * half-valid pack can never shadow the builtin fallback with an empty table.
 */
internal object HotwordTsv {

    /** Lowercase letters only – the keyboard side compares this with the typed preedit. */
    private val PINYIN_PATTERN = Regex("[a-z]{1,60}")
    private val WEIGHT_PATTERN = Regex("""[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?""")

    /** The v1 limit counts Unicode code points rather than UTF-16 code units. */
    const val MAX_WORD_LENGTH = 32

    /** Hard ceiling for a single pack; 8 MiB of TSV is already ~800k entries. */
    const val MAX_ENTRIES = 200_000

    /** Upper bound of the weight column, keeps the ranking math in a sane range. */
    const val MAX_WEIGHT = 100.0

    /**
     * @return all entries, or null when any line is malformed
     */
    fun parse(text: String): List<Hotword>? {
        val result = ArrayList<Hotword>(1024)
        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            val columns = line.split('\t')
            if (columns.size != 4) return null
            val word = columns[0].trim()
            val pinyin = columns[1].trim()
            val rawWeight = columns[2].trim()
            val category = HotwordCategory.fromLabel(columns[3].trim()) ?: return null
            if (word.isEmpty() || word.length > MAX_WORD_LENGTH * 2 ||
                word.codePointCount(0, word.length) > MAX_WORD_LENGTH || word.any(Char::isISOControl)
            ) return null
            if (!PINYIN_PATTERN.matches(pinyin)) return null
            if (!WEIGHT_PATTERN.matches(rawWeight)) return null
            val weight = rawWeight.toDoubleOrNull() ?: return null
            if (!weight.isFinite() || weight < 0.0 || weight > MAX_WEIGHT) return null
            result += Hotword(word, pinyin, weight.toFloat(), category)
            if (result.size > MAX_ENTRIES) return null
        }
        return result
    }

    /** Serialize back to the pack format; used by the tests and by pack inspection tooling. */
    fun encode(words: List<Hotword>): String = buildString {
        append("# word\tpinyin\tweight\tcategory\n")
        for (hotword in words) {
            append(hotword.word)
            append('\t')
            append(hotword.pinyin)
            append('\t')
            append(hotword.weight)
            append('\t')
            append(hotword.category.label)
            append('\n')
        }
    }
}
