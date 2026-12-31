// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.data.lexicon.MixedReadingIndex
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Index-level recall only. This does not exercise the engine, candidate strip or commit. */
class VerifiedVocabularyReplayTest {
    private val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
    private fun rows(name: String) = File(assets, "dictionaries/$name.tsv").readLines()
    private fun digits(code: String) = code.map { "22233344455566677778889999"[it - 'a'] }.joinToString("")

    @Test
    fun replayVerifiedReadingsAgainstLocalIndexes() {
        val additions = rows("verified-vocabulary").drop(1).filterNot { it.startsWith("#") }
        val daily = rows("daily-vocabulary") + additions
        val full = File(assets, "usr/share/fcitx5/pinyin/t9-full.txt").useLines {
            NineKeyFull.parse(it, daily.asSequence())
        }
        val extra = rows("personal-vocabulary") + rows("common-readings") +
            rows("hotwords").map { it.substringAfter('\t') }
        val letters = MixedReadingIndex((daily + extra.map { it.replace(' ', '\'') }).asSequence())
        val total = mutableMapOf<String, Int>()
        val first = mutableMapOf<String, Int>()
        val found = mutableMapOf<String, Int>()
        fun measure(mode: String, word: String, values: List<String>) {
            total[mode] = total.getOrDefault(mode, 0) + 1
            if (values.firstOrNull() == word) first[mode] = first.getOrDefault(mode, 0) + 1
            if (word in values) found[mode] = found.getOrDefault(mode, 0) + 1
            else println("Unresolved $mode $word / $values")
        }
        for (row in additions) {
            val (word, reading) = row.split('\t')
            val parts = reading.split('\'')
            val code = parts.joinToString("")
            val initials = parts.joinToString("") { it.first().toString() }
            val mixed = parts.first() + initials.drop(1)
            measure("9/full", word, full.exactEntries(digits(code)).map { it.first })
            measure("9/initial", word, full.dailyShortWords(digits(initials)))
            measure("26/full", word, letters.lookup(code, false).map { it.word })
            if (mixed != code && mixed != initials) {
                measure("26/mixed", word, letters.lookup(mixed, false).map { it.word })
            }
            val i = code.length / 2
            val repeat = code.take(i) + code.drop(i - 1)
            if (repeat.length >= 5) {
                measure("26/repeat", word, letters.lookup(repeat, true).filter { it.typo }.map { it.word })
            }
        }
        println("Verified vocabulary index results: total=$total first=$first found=$found")
        assertTrue(additions.size >= 460)
        for (mode in listOf("9/full", "9/initial", "26/full")) {
            assertTrue("$mode $found", found[mode] == additions.size)
        }
        for (mode in listOf("26/mixed", "26/repeat")) {
            val size = total.getValue(mode)
            assertTrue("$mode $found / $size", size >= 400 && found.getOrDefault(mode, 0) * 100 >= size * 95)
        }
    }
}
