/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyReading
import org.fcitx.fcitx5.android.input.ninekey.NineKeyReadingCache
import timber.log.Timber

/** The character table is published once from the loader. Word readings follow lexicon generations. */
internal class NineKeyCandidateReadings {
    @Volatile private var charReadingTable: Map<Char, String>? = null
    private val readingCache = NineKeyReadingCache()
    val lookup: (String) -> String? = ::fullPinyinOf

    /** Use the first syllable to select the directory, but all syllables for initials and commits. */
    fun readingOf(candidate: String): String? {
        if (candidate.length == 1) return charReadingTable?.get(candidate[0])
        val pinyin = fullPinyinOf(candidate) ?: return null
        return pinyin.substringBefore('\'').takeIf { it.isNotBlank() }
    }

    fun fullPinyinOf(word: String): String? {
        // The index shard and the later reading shard share a generation. A cold miss must not
        // shadow the newly published reading until the next dictionary reload.
        val generation = NineKeyLexicon.generation()
        val full = NineKeyLexicon.current()?.full ?: return null
        if (full === NineKeyFull.EMPTY) return null
        return readingCache.pinyin(word, generation) { candidate -> full.pinyinOf(candidate) }
    }

    fun initialsOfWord(word: String): String? {
        val reading = if (word.length == 1) {
            charReadingTable?.get(word[0])
        } else {
            fullPinyinOf(word)
        }
        return NineKeyReading.initials(reading)
    }

    fun segmentReading(word: String): String? {
        if (word.isEmpty()) return null
        if (word.length == 1) return readingOf(word)
        return fullPinyinOf(word)?.replace('\'', ' ')
    }

    fun readingDigits(word: String): String {
        if (word.isEmpty()) return ""
        if (word.length == 1) {
            val single = charReadingTable?.get(word[0])
            if (!single.isNullOrBlank()) return NineKeyCandidateRules.encodeDigits(single)
        }
        val pinyin = fullPinyinOf(word) ?: return ""
        return NineKeyCandidateRules.encodeDigits(pinyin)
    }

    fun loadCharReadings(context: Context) {
        val map = HashMap<Char, String>(1 shl 14)
        runCatching {
            context.assets.open("handwriting/pinyin.tsv").bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val tab = line.indexOf('\t')
                    if (tab != 1 || map.containsKey(line[0])) return@forEach
                    val syllable = normalizeSyllable(line.substring(tab + 1))
                    if (syllable.isNotEmpty()) map[line[0]] = syllable
                }
            }
        }.onFailure { Timber.w(it, "nine-key: failed to load handwriting char readings") }
        charReadingTable = map
    }

    private fun normalizeSyllable(raw: String): String = buildString {
        for (ch in raw.lowercase()) {
            val base = when (ch) {
                'ā', 'á', 'ǎ', 'à' -> 'a'
                'ē', 'é', 'ě', 'è' -> 'e'
                'ī', 'í', 'ǐ', 'ì' -> 'i'
                'ō', 'ó', 'ǒ', 'ò' -> 'o'
                'ū', 'ú', 'ǔ', 'ù' -> 'u'
                'ǖ', 'ǘ', 'ǚ', 'ǜ', 'ü' -> 'v'
                'ń', 'ň', 'ǹ' -> 'n'
                'ḿ' -> 'm'
                else -> ch
            }
            if (base in 'a'..'z') append(base)
        }
    }
}
