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

import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking as CoreRanking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reproducible evidence for S3: for each acceptance query, build candidates from the shipped
 * `t9-index.txt`, run the existing core ranking, then run the S3 context layer with the real
 * `zh-bigram.bin` model and print the before/after top three.
 *
 * The test is intentionally a reporting harness: it never fails on a row that does not change.
 * Rows without any context signal are printed as `unchanged` (the layer must not invent a boost).
 */
class NineKeyRankingEvidenceTest {

    private fun assetsDir(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val candidate = File(dir, "app/src/main/assets")
            if (File(candidate, "langmodel/zh-bigram.bin").isFile) return candidate
            val module = File(dir, "src/main/assets")
            if (File(module, "langmodel/zh-bigram.bin").isFile) return module
            dir = dir.parentFile ?: return@repeat
        }
        error("assets not found from ${System.getProperty("user.dir")}")
    }

    private val queries = listOf("249", "kym", "zgdx", "haoba", "826226", "43", "58", "95", "39", "74")

    private fun toDigits(query: String): String {
        val out = StringBuilder(query.length)
        for (char in query.lowercase()) {
            when (char) {
                in 'a'..'c' -> out.append('2')
                in 'd'..'f' -> out.append('3')
                in 'g'..'i' -> out.append('4')
                in 'j'..'l' -> out.append('5')
                in 'm'..'o' -> out.append('6')
                in 'p'..'s' -> out.append('7')
                in 't'..'v' -> out.append('8')
                in 'w'..'z' -> out.append('9')
                in '0'..'9' -> out.append(char)
                else -> Unit
            }
        }
        return out.toString()
    }

    /** Streaming parse: keeps only the requested keys, so 15 MB of index does not stay in memory. */
    private fun readIndex(file: File, wanted: Set<String>): Map<String, List<String>> {
        val result = HashMap<String, List<String>>(wanted.size)
        file.useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val key = line.substring(0, eq)
                if (key !in wanted) continue
                val words = line.substring(eq + 1).split('|').filter { it.isNotEmpty() }
                result[key] = words
            }
        }
        return result
    }

    private fun readSyllables(file: File): Map<String, String> {
        val map = HashMap<String, String>(512)
        if (!file.isFile) return map
        file.useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                val parts = line.split('\t')
                if (parts.size >= 2 && parts[1].isNotEmpty()) {
                    map.putIfAbsent(parts[0].lowercase(), parts[1])
                }
            }
        }
        return map
    }

    /** Minimal little-endian view over the two langmodel assets. */
    private class BigramTable(bigramFile: File, vocabFile: File) {
        private val data: ByteBuffer = ByteBuffer.wrap(bigramFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        private val vocab: ByteBuffer = ByteBuffer.wrap(vocabFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val vocabSize: Int = data.getInt(8)
        val bigramCount: Int = data.getInt(12)
        private val unigramOffset: Int = data.getInt(16)
        private val offsetsOffset: Int = data.getInt(20)
        private val entriesOffset: Int = data.getInt(24)
        private val unigramMin: Float = data.getFloat(28)
        private val unigramScale: Float = data.getFloat(32)
        private val bigramMin: Float = data.getFloat(36)
        private val bigramScale: Float = data.getFloat(40)

        private fun hash64(bytes: ByteArray): Long {
            var value = -0x340D631B7BDDDCDBL
            for (byte in bytes) {
                value = value xor (byte.toLong() and 0xFF)
                value *= 0x100000001B3L
            }
            return value
        }

        fun id(word: String): Int {
            val target = hash64(word.toByteArray(Charsets.UTF_8))
            var low = 0
            var high = vocabSize - 1
            while (low <= high) {
                val middle = (low + high) ushr 1
                val candidate = vocab.getLong(12 + middle * 8)
                when {
                    candidate < target -> low = middle + 1
                    candidate > target -> high = middle - 1
                    else -> return middle
                }
            }
            return -1
        }

        fun unigram(id: Int): Float {
            if (id < 0 || id >= vocabSize) return unigramMin
            return unigramMin + (data.getShort(unigramOffset + id * 2).toInt() and 0xFFFF) * unigramScale
        }

        /** `logP(next|prev)` shifted so unseen pairs are exactly 0. */
        fun normalized(prev: Int, next: Int): Float {
            if (prev < 0 || next < 0 || prev >= vocabSize) return 0f
            val start = data.getInt(offsetsOffset + prev * 4)
            val end = data.getInt(offsetsOffset + (prev + 1) * 4)
            var low = start
            var high = end - 1
            while (low <= high) {
                val middle = (low + high) ushr 1
                val base = entriesOffset + middle * 6
                val candidate = data.getInt(base)
                when {
                    candidate < next -> low = middle + 1
                    candidate > next -> high = middle - 1
                    else -> {
                        val quantized = data.getShort(base + 4).toInt() and 0xFFFF
                        return (bigramMin + quantized * bigramScale) - bigramMin
                    }
                }
            }
            return 0f
        }

        fun topNext(prev: Int, limit: Int): List<Int> {
            if (prev < 0 || prev >= vocabSize || limit <= 0) return emptyList()
            val start = data.getInt(offsetsOffset + prev * 4)
            val end = data.getInt(offsetsOffset + (prev + 1) * 4)
            if (end <= start) return emptyList()
            val scored = ArrayList<Pair<Int, Float>>(end - start)
            for (index in start until end) {
                val base = entriesOffset + index * 6
                val next = data.getInt(base)
                val quantized = data.getShort(base + 4).toInt() and 0xFFFF
                scored += next to quantized.toFloat()
            }
            return scored.sortedByDescending { it.second }.take(limit).map { it.first }
        }
    }

    @Test
    fun tenQueryBeforeAfterTable() {
        val assets = assetsDir()
        val pinyin = File(assets, "usr/share/fcitx5/pinyin")
        val ninekey = File(assets, "ninekey")
        val digits = queries.map { toDigits(it) }
        val index = readIndex(File(pinyin, "t9-index.txt"), digits.toSet())
        val syllableKeys = readSyllables(File(ninekey, "t9-syllables.tsv"))
        val polyphone = NineKeyPolyphoneIndex.parse(File(ninekey, "t9-polyphone.tsv").readLines().asSequence())
        val table = BigramTable(File(assets, "langmodel/zh-bigram.bin"), File(assets, "langmodel/vocab.bin"))

        // Reverse map only for the words the queries can produce; ids elsewhere are unresolvable.
        val wordsById = HashMap<Int, String>()
        for (key in digits) {
            for (word in index[key].orEmpty()) {
                val id = table.id(word)
                if (id >= 0) wordsById.putIfAbsent(id, word)
            }
        }
        File(ninekey, "t9-chars.tsv").useLines { lines ->
            for (line in lines) {
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.lastIndex) continue
                val char = line.substring(tab + 1)
                if (char.length != 1) continue
                val id = table.id(char)
                if (id >= 0) wordsById.putIfAbsent(id, char)
            }
        }

        // Pick a plausible preceding word per query so the context factors have something to work with.
        val contexts = listOf("这个", "你", "中国", "你", "上", "很", "想", "去", "在", "去")
        val predictionsByRow = HashMap<Int, List<String>>()
        for ((row, context) in contexts.withIndex()) {
            val previousId = table.id(context)
            predictionsByRow[row] = table.topNext(previousId, 8).mapNotNull { wordsById[it] }
        }

        val scorer = object : NineKeyBigramScorer {
            override fun id(word: String): Int = table.id(word)
            override fun unigram(id: Int): Float = table.unigram(id)
            override fun normalizedBigram(previous: String, next: String): Float {
                // normalized() is logP shifted so unseen pairs are 0; map the observed range to 0..1.
                val value = table.normalized(table.id(previous), table.id(next))
                return (value / 12f).coerceIn(0f, 1f)
            }
        }

        val report = StringBuilder()
        report.append("query\tdigits\tbaseline top3\tS3 top3\tchanged\treason\tvocabIds\n")
        var changed = 0
        for ((row, query) in queries.withIndex()) {
            val key = digits[row]
            val words = index[key].orEmpty().take(40)
            if (words.isEmpty()) {
                report.append("$query\t$key\t(no candidates)\t-\t-\n")
                continue
            }
            val candidates = words.mapIndexed { position, word ->
                CoreRanking.Candidate(
                    word = word,
                    code = key,
                    baseScore = (1.0 - position * 0.01).coerceAtLeast(0.1),
                    source = CoreRanking.Source.EXACT
                )
            }
            val baseline = CoreRanking.rank(candidates)
            val before = baseline.take(3).joinToString("/") { "${it.word}:${"%.3f".format(it.score)}" }
            val signals = NineKeyRanking.Signals(
                previousWord = contexts[row],
                predictions = predictionsByRow[row].orEmpty(),
                bigram = scorer,
                usage = NineKeyRanking.NineKeyUsageProvider.NONE,
                polyphone = polyphone,
                keyOfSyllable = { syllable -> syllableKeys[syllable] }
            )
            val afterList = NineKeyRanking.rerank(baseline, signals).take(3)
            val after = afterList.joinToString("/") { "${it.word}:${"%.3f".format(it.finalScore)}" }
            val isChanged = baseline.take(3).map { it.word } != afterList.map { it.word }
            if (isChanged) changed++
            // 真实不变量（而不是「表头非空」）：重排只能重新排列既有候选，不能造词、不能丢词，
            // 分数必须有限。这三条任何一条坏了都说明 rerank 在改写候选集合，而不是排序。
            assertEquals(
                "重排不能凭空造词 $query",
                afterList.map { it.word }.toSet().minus(baseline.map { it.word }.toSet()),
                emptySet<String>(),
            )
            assertEquals("重排不能丢候选 $query", minOf(3, words.size), afterList.size)
            assertTrue(
                "重排后的分数必须是有限值 $query",
                afterList.all { it.finalScore.isFinite() },
            )
            val reason = afterList.firstOrNull()?.reasons?.joinToString("+").orEmpty().ifEmpty { "-" }
            val vocabIds = words.take(3).joinToString(",") { "$it=${table.id(it)}" }
            report.append("$query\t$key\t$before\t$after\t${if (isChanged) "yes" else "no"}\t$reason\t$vocabIds\n")
        }
        // Calibration demo: the device usage file is not available in a JVM test, so feed a synthetic
        // usage score for the runner-up of query "43" to show that prior x learning can reorder.
        run {
            val row = 5
            val key = digits[row]
            val words = index[key].orEmpty().take(40)
            val candidates = words.mapIndexed { position, word ->
                CoreRanking.Candidate(
                    word = word,
                    code = key,
                    baseScore = (1.0 - position * 0.01).coerceAtLeast(0.1),
                    source = CoreRanking.Source.EXACT
                )
            }
            val baseline = CoreRanking.rank(candidates)
            val usage = NineKeyRanking.NineKeyUsageProvider { word -> if (word == "河蟹") 0.6 else 0.0 }
            val signals = NineKeyRanking.Signals(usage = usage)
            val after = NineKeyRanking.rerank(baseline, signals).take(3)
            report.append(
                "calibration demo (synthetic usage=0.6 for 河蟹): " +
                    baseline.take(3).joinToString("/") { it.word } + " -> " +
                    after.joinToString("/") { "${it.word}:${"%.3f".format(it.finalScore)}" } + "\n"
            )
        }
        report.append("changed rows: $changed/${queries.size}; contexts=$contexts\n")
        println(report)
        // 探针本身要有产出：表头 + 每条 query 至少一行 + 校准行 + 汇总行，少一行就说明有 query 被静默吞掉。
        assertTrue(
            "探针表行数不足（每条 query 必须留痕）：${report.lines().count { it.isNotBlank() }} 行",
            report.lines().count { it.isNotBlank() } >= queries.size + 2,
        )
        assertTrue("诊断表应记录 10 条 query 的重排结果", report.contains("changed rows:"))
    }
}
