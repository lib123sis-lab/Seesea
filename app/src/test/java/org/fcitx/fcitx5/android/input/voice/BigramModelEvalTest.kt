/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.lm.BigramModel

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Offline evaluation for the shipped bigram model.
 *
 * Runs the real corrector against 200 clean sentences sampled from a held out Wikipedia slice
 * (lines 200000..204999 of the training corpus) and compares how often the legacy greedy pass and
 * the bigram pass rewrite a sentence that was already correct.
 */
class BigramModelEvalTest {
    private val assets = File("src/main/assets")
    private val charSyllables = HashMap<Char, List<String>>(16_384)
    private val entries = HashMap<String, MutableList<PinyinHomophoneCorrector.Entry>>(16_384)

    @Test
    fun cleanSentencesAreNotOverCorrected() {
        loadSyllables()
        loadVocabulary("dictionaries/personal-vocabulary.tsv", 3.0)
        loadVocabulary("dictionaries/daily-vocabulary.tsv", 2.5)
        loadVocabulary("dictionaries/music-vocabulary.tsv", 1.2)

        println("assets=${assets.absolutePath} syllables=${charSyllables.size} entries=${entries.size}")
        assertTrue("syllables missing", charSyllables.size > 10_000)
        assertTrue("vocabulary missing", entries.size > 1_000)
        val sentences = File("src/test/resources/langmodel/eval-sentences.txt")
            .readLines()
            .filter { it.isNotBlank() }
        assertTrue("evaluation set is missing", sentences.size >= 200)

        val legacy = PinyinHomophoneCorrector(charSyllables, entries, null, 1.0, 0.0)
        val started = System.nanoTime()
        val model = BigramModel.open(
            File(assets, "langmodel/zh-bigram.bin"),
            File(assets, "langmodel/vocab.bin"),
        )
        val loadMs = (System.nanoTime() - started) / 1_000_000
        assertNotNull("bigram model failed to load", model)
        val scored = PinyinHomophoneCorrector(charSyllables, entries, model, 1.0, 1.2)

        var legacyChanged = 0
        var bigramChanged = 0
        var legacyOnly = 0
        var bigramOnly = 0
        var changedChars = 0
        for (sentence in sentences) {
            val a = legacy.correct(sentence)
            val b = scored.correct(sentence)
            if (a != sentence) legacyChanged++
            if (b != sentence) bigramChanged++
            if (a != sentence && b == sentence) legacyOnly++
            if (a == sentence && b != sentence) {
                bigramOnly++
                println("bigram-only change: $sentence -> $b")
            }
            changedChars += b.indices.count { it < a.length && a[it] != b[it] }
        }
        println(
            "eval sentences=${sentences.size} legacyChanged=$legacyChanged bigramChanged=$bigramChanged " +
                "legacyOnly=$legacyOnly bigramOnly=$bigramOnly changedChars=$changedChars loadMs=$loadMs"
        )
        assertTrue(
            "bigram pass rewrote more sentences than the legacy pass " +
                "(legacy=$legacyChanged, bigram=$bigramChanged)",
            bigramChanged <= legacyChanged,
        )
    }

    @Test
    fun nonWordHomophoneErrorsAreStillRecovered() {
        loadSyllables()
        loadVocabulary("dictionaries/personal-vocabulary.tsv", 3.0)
        loadVocabulary("dictionaries/daily-vocabulary.tsv", 2.5)
        loadVocabulary("dictionaries/music-vocabulary.tsv", 1.2)
        val bySyllable = HashMap<String, MutableList<Char>>(16_384)
        for ((char, readings) in charSyllables) {
            bySyllable.getOrPut(readings.first()) { ArrayList(2) }.add(char)
        }
        val words = entries.values.flatten().map { it.word }.filter { it.length == 2 }.distinct()
        val sentences = File("src/test/resources/langmodel/eval-sentences.txt")
            .readLines()
            .filter { it.isNotBlank() }
        val legacy = PinyinHomophoneCorrector(charSyllables, entries, null, 1.0, 0.0)
        val model = BigramModel.open(
            File(assets, "langmodel/zh-bigram.bin"),
            File(assets, "langmodel/vocab.bin"),
        ) ?: return
        val scored = PinyinHomophoneCorrector(charSyllables, entries, model, 1.0, 1.2)

        var cases = 0
        var legacyFixes = 0
        var bigramFixes = 0
        for (sentence in sentences) {
            var corrupted: String? = null
            var expected: String? = null
            for (word in words) {
                val at = sentence.indexOf(word)
                if (at < 0) continue
                val syllable = charSyllables[word[0]]?.first() ?: continue
                val replacement = bySyllable[syllable]?.firstOrNull { it != word[0] } ?: continue
                corrupted = sentence.substring(0, at) + replacement + sentence.substring(at + 1)
                expected = sentence
                break
            }
            if (corrupted == null || expected == null) continue
            cases++
            val a = legacy.correct(corrupted)
            val b = scored.correct(corrupted)
            if (a == expected) legacyFixes++
            if (b == expected) bigramFixes++
            if (a != b) println("recall change: $corrupted -> legacy $a / bigram $b (expected $expected)")
        }
        println("recall eval cases=$cases legacyFixes=$legacyFixes bigramFixes=$bigramFixes")
        assertTrue("not enough injected error cases", cases >= 20)
        // Context may prefer a different valid homophone (他们/她们/它们); allow a small margin.
        assertTrue(
            "the bigram pass recovered too many fewer errors than the legacy pass " +
                "(legacy=$legacyFixes, bigram=$bigramFixes)",
            bigramFixes * 10 >= legacyFixes * 9,
        )
    }
    private fun loadSyllables() {
        File(assets, "handwriting/pinyin.tsv").bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line[0] !in '\u4e00'..'\u9fff') continue
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val reading = baseSyllable(line.substring(tab + 1))
                if (reading.isEmpty()) continue
                charSyllables[line[0]] = listOf(reading)
            }
        }
    }

    private fun loadVocabulary(asset: String, baseWeight: Double) {
        File(assets, asset).bufferedReader().useLines { lines ->
            lines.drop(1).forEach { line ->
                if (line.isBlank()) return@forEach
                val columns = line.split('\t')
                if (columns.size < 2) return@forEach
                val word = columns[0].trim()
                if (word.length < 2 || word.any { it !in '\u4e00'..'\u9fff' }) return@forEach
                val key = columns[1].trim().lowercase()
                if (key.isEmpty() || key.split('\'').size != word.length) return@forEach
                val weight = baseWeight + 0.1 * (word.length - 2)
                entries.getOrPut(key) { ArrayList(2) }
                    .add(PinyinHomophoneCorrector.Entry(word, weight))
            }
        }
    }

    private fun baseSyllable(reading: String): String {
        val builder = StringBuilder(reading.length)
        val first = reading.trim().split(' ').firstOrNull() ?: return ""
        for (char in first.lowercase()) {
            val plain = when (char) {
                'ā', 'á', 'ǎ', 'à' -> 'a'
                'ē', 'é', 'ě', 'è' -> 'e'
                'ī', 'í', 'ǐ', 'ì' -> 'i'
                'ō', 'ó', 'ǒ', 'ò' -> 'o'
                'ū', 'ú', 'ǔ', 'ù' -> 'u'
                'ǖ', 'ǘ', 'ǚ', 'ǜ', 'ü' -> 'v'
                'ń', 'ň', 'ǹ' -> 'n'
                in 'a'..'z' -> char
                else -> continue
            }
            builder.append(plain)
        }
        return builder.toString()
    }
}
