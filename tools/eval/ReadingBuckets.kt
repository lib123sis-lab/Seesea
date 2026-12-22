// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import java.io.File
import org.fcitx.fcitx5.android.input.candidates.sentence.LongSentenceWords
import org.fcitx.fcitx5.android.input.candidates.sentence.PinyinLattice
import org.fcitx.fcitx5.android.data.ranking.JiebaPos

/** Compile as a friend of the app module. Run from the repository root.
 * After compiling release Kotlin classes, with a matching Kotlin compiler:
 *   classes="$PWD/app/build/tmp/kotlin-classes/release"
 *   kotlinc -jvm-target 11 -Xfriend-paths="$classes" -cp "$classes:$ANDROID_JAR" \
 *     tools/eval/ReadingBuckets.kt -d /tmp/reading-buckets.jar
 *   kotlin -cp "/tmp/reading-buckets.jar:$classes:$ANDROID_JAR" \
 *     org.fcitx.fcitx5.android.input.candidates.ReadingBucketsKt cases.tsv
 *
 * Compare compact+tail and combined+tail with the same packed dictionary.
 * Probe the long decoder for codes of 7 to 40 letters using the first three lattice
 * paths and direct asset character order. No native tickets, editor history,
 * primary preedit segmentation, or candidate strip ordering are simulated.
 */
fun main(args: Array<String>) {
    val assets = File("app/src/main/assets")
    val source = assets.resolve("lexicon/readings.tsv").useLines { SeeseaLexicon.parse(it) }
    val priorities = assets.resolve("ninekey/initials-priority.txt").readLines()
    val index = CommonReadings.build(source.rows.asSequence(), priorities, source.scores)
    val lm = org.fcitx.fcitx5.android.data.lm.WordBigram.load(assets.resolve("ranking/word-bigram.bin"))
    check(lm.isLoaded)
    val packed = assets.resolve("lexicon/full.slx").inputStream().use { PackedReadings.read(it) }
    val full = NineKeyFull.fromPacked(packed, source.daily)
    val tags = assets.resolve("ranking/jieba-pos.tsv").useLines { JiebaPos.parse(it) }
    val syllables = NineKeySyllables.forTests(assets.resolve("ninekey/t9-syllables.tsv").readLines()
        .filterNot { it.isBlank() || it.startsWith("#") }.map { line ->
            val parts = line.split('\t')
            NineKeySyllables.Entry(parts[0], parts[1], parts[2].toInt())
        })
    val chars = assets.resolve("pinyin/syllable-chars.tsv").readLines()
        .filterNot { it.isBlank() || it.startsWith("#") }.associate {
            it.substringBefore('\t') to it.substringAfter('\t').take(1)
        }
    val cases = File(args.first()).readLines().drop(1).map { it.split('\t') }
        .filter { args.size == 1 || it[0] in args.drop(1) }
    val external = cases.filter { it[5].startsWith("Tatoeba:") }
        .map { it.toMutableList().apply { this[0] += "-external" } }
    for ((group, rows) in (cases + external).groupBy { it[0] }) {
        val compactRanks = mutableListOf<Int>()
        val tailRanks = mutableListOf<Int>()
        val combinedRanks = mutableListOf<Int>()
        val ranks = rows.map { row ->
            require(row[1] == "26")
            val code = row[3]
            val compact = index.lookup(code, true)
            compactRanks += compact.words.indexOf(row[4])
            val tail = full.spelledWords(code, 32)
            tailRanks += (compact.words + tail).distinct().indexOf(row[4])
            val matches = compact.withPackedWord(code, full)
            val sentence = if (code.length in 7..40) {
                val paths = PinyinLattice.segmentations(code, syllables).take(3)
                val short = paths.any { it.size <= 6 }
                val allowed = if (!short) paths else paths.filter { it.size <= 6 }
                if (!short || paths.first().size in 4..6) LongSentenceWords.decode(allowed, full, tags::has, chars::get, lm)
                else emptyList()
            } else emptyList()

            combinedRanks += (matches.words + sentence + tail).distinct().indexOf(row[4])
            (matches.words + sentence).distinct().indexOf(row[4])
        }
        for ((name, values) in listOf("compact" to compactRanks, "compact+tail" to tailRanks,
                "compact+unique+sentence" to ranks, "combined+tail" to combinedRanks)) {
            val hits = listOf(1, 3, 10).map { k -> values.count { it in 0 until k } }
            println("$group $name n=${rows.size} top1/3/10=$hits absent=${values.count { it < 0 }}")
        }
    }
}
