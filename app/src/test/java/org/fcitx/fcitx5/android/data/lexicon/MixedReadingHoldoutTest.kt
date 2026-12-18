// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Frozen before this expansion. 583 existing ranking/common-phrases.tsv pairs
 * whose full input agrees with pypinyin 0.55.0. Only the test reads this file.
 * Unlike the asset round-trip test this keeps out-of-vocabulary misses.
 */
class MixedReadingHoldoutTest {
    @Test
    fun reportIndependentQueries() {
        val root = listOf(File("."), File("..")).first { File(it, "tools/eval/fixtures/heldout-common.tsv").isFile }
        val dict = File(root, "app/src/main/assets/dictionaries")
        val rows = listOf("daily-vocabulary", "verified-vocabulary", "personal-vocabulary", "common-readings", "hotwords")
            .flatMap { name ->
                File(dict, "$name.tsv").readLines().map {
                    (if (name == "hotwords") it.substringAfter('\t') else it).replace(' ', '\'')
                }
            }
        val index = MixedReadingIndex(rows.asSequence())
        val fixtures = File(root, "tools/eval/fixtures/heldout-common.tsv").readLines()
        assertTrue(fixtures.size >= 580)
        val seen = mutableSetOf<Pair<String, String>>()
        val totals = mutableMapOf<String, Int>()
        val first = mutableMapOf<String, Int>()
        val found = mutableMapOf<String, Int>()
        var noisy = 0
        var unexpectedCorrections = 0
        for (row in fixtures) {
            val (word, raw) = row.split('\t')
            val parts = raw.split('\'')
            val full = parts.joinToString("")
            fun measure(mode: String, input: String) {
                if (input.length < 3 || !seen.add(input to word)) return
                val result = index.lookup(input, true)
                totals[mode] = totals.getOrDefault(mode, 0) + 1
                if (result.firstOrNull()?.word == word) first[mode] = first.getOrDefault(mode, 0) + 1
                if (result.any { it.word == word }) found[mode] = found.getOrDefault(mode, 0) + 1
            }
            measure("full", full)
            if (index.lookup(full, true).any { it.typo && it.word != word }) unexpectedCorrections++
            measure("initial", parts.joinToString("") { it.take(1) })
            measure("mixed", parts.dropLast(1).joinToString("") { it.take(1) } + parts.last())
            measure("digraph", parts.joinToString("") { if (it.startsWith("zh") || it.startsWith("ch") || it.startsWith("sh")) it.take(2) else it.take(1) })
            val i = full.length / 2
            if (full.length >= 5) {
                measure("repeat", full.take(i) + full.drop(i - 1))
                measure("swap", full.take(i - 1) + full[i] + full[i - 1] + full.drop(i + 1))
                measure("omission", full.removeRange(i, i + 1))
                val keys = "qwertyuiop asdfghjkl zxcvbnm "
                val at = keys.indexOf(full[i])
                val neighbor = keys[if (keys[at + 1] == ' ') at - 1 else at + 1]
                measure("neighbor", full.take(i) + neighbor + full.drop(i + 1))
                if (index.lookup(full.take(i) + "vv" + full.drop(i), true).isNotEmpty()) noisy++
            }
        }
        println("Held-out index total=$totals first=$first found=$found doubleInsertHits=$noisy unexpectedCorrections=$unexpectedCorrections")
        // Keep the previous index's recall for established modes, and require
        // actual improvements in the two newly supported modes.
        for ((mode, floor) in mapOf("full" to 292, "initial" to 77, "mixed" to 290,
            "repeat" to 281, "swap" to 275, "omission" to 90, "digraph" to 70, "neighbor" to 130)) {
            assertTrue("$mode $found", found.getOrDefault(mode, 0) >= floor)
        }
        assertTrue("Unexpected corrections rose above baseline", unexpectedCorrections <= 1)
        assertTrue("Two unrelated insertions should not trigger correction", noisy == 0)
    }
}
