/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * E7 单测：`t9-index` 的「按前缀取一段」现在是桶内二分（[NineKeyTable.appendPrefixWords]
 * 按 key 长度分组定位，再沿前缀连续段前进）。这里用 258 之前的**全表线性扫描**当参照实现，
 * 在真实 `t9-index.txt`（20 万桶 / 80 万词）上逐条对比命中结果，证明二分没有改变任何一个
 * 候选；如果哪天表不再有序，这个对比会立刻变红。
 *
 * E7.1 追加三组用例：长度组的结构不变量、倒排索引在 20 万键上的重建成本，以及「单位前缀不再
 * 扫整段 run」的 `startsWith` 调用次数上限（[NineKeyTable.startsWithCalls]）。
 *
 * 参照实现从 [NineKeyTable.asMap] 读表（keys 升序、桶内保留文件顺序），排序/去重/截断规则
 * 与线上实现逐字相同。
 *
 * 另外覆盖：空前缀、超长前缀、桶边界（精确桶不进前缀结果、run 结束后不越界）、排序上落在
 * 中间但不存在的前缀，以及 P2 只读诊断 [NineKeyLexicon.diagnostics] 的数字合理性（总词数
 * > 10 万）。
 */
class NineKeyLexiconBisectTest {

    companion object {
        private fun pinyinDir(): File {
            var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
            repeat(6) {
                val candidate = File(dir, "app/src/main/assets/usr/share/fcitx5/pinyin")
                if (File(candidate, "t9-index.txt").isFile) return candidate
                dir = dir.parentFile ?: return@repeat
            }
            error("pinyin assets not found from ${System.getProperty("user.dir")}")
        }

        /** 线上同一份 `t9-index.txt` 解析出来的表（整类共享，避免重复解析 15 MB）。 */
        private val indexTable: NineKeyTable by lazy {
            File(pinyinDir(), "t9-index.txt").bufferedReader().useLines { lines ->
                NineKeyCandidateRules.parseIndexTable(lines)
            }
        }

        /** 参照实现读的表视图；`keys` 升序，所以线性扫的顺序就是线上 keys 数组的顺序。 */
        private val indexMap: Map<String, List<String>> by lazy { indexTable.asMap() }
    }

    /**
     * 258 之前的实现：`for (i in keys.indices)` 全表线性扫描 + `startsWith` 过滤，然后按 key
     * 长度降序（同一长度保持键序）去重截断。与线上的唯一差别是起点：这里是 0，线上是
     * 「从最长长度往下、每组二分」得到的第一个命中位置。两者结果一致 <=> 表确实按 key 有序、
     * 且长度子序列里的前缀段仍然连续。
     */
    private fun linearPrefixWords(
        table: Map<String, List<String>>,
        digits: String,
        max: Int,
    ): List<String> {
        if (digits.isEmpty() || max <= 0) return emptyList()
        val hits = ArrayList<Pair<Int, String>>()
        for ((key, words) in table) {
            if (!key.startsWith(digits)) continue
            if (key.length > digits.length) {
                val prefix = words[0].take(digits.length)
                if (prefix.length == digits.length) hits.add(key.length to prefix)
            }
        }
        hits.sortByDescending { it.first }
        val ranked = ArrayList<String>()
        val seen = HashSet<String>()
        for ((_, prefix) in hits) {
            if (!seen.add(prefix)) continue
            ranked.add(prefix)
            if (ranked.size >= max) break
        }
        return ranked
    }

    @Test
    fun compactIndexPreservesEveryShippedBucketAndPrefixOrder() {
        val compact = requireNotNull(NineKeyTable.compactIndex(File(pinyinDir(), "t9-index.txt").readBytes()))
        assertEquals(indexTable.size, compact.size)
        assertTrue(compact.approximateBytes() < indexTable.approximateBytes() / 2)
        val actual = ArrayList<String>()
        for ((digits, words) in indexTable.asMap()) {
            actual.clear()
            compact.appendWords(digits, actual)
            assertEquals(digits, words, actual)
        }
        for (digits in listOf("2", "9", "97", "97767", "96348", "64426", "99999999")) {
            assertEquals(digits, prefixWords(indexTable, digits, 40), prefixWords(compact, digits, 40))
        }
    }

    @Test
    fun compactIndexDefersNonCanonicalRowsToTextParser() {
        for (body in listOf("22=甲|甲", "22=甲|", "22=甲\n22=乙", "23=乙\n22=甲", "22= 甲", "22=")) {
            val input = "#t9-index v2\n$body".toByteArray()
            assertTrue(body, NineKeyTable.compactIndex(input) == null)
        }
    }

    private fun prefixWords(table: NineKeyTable, digits: String, max: Int): List<String> {
        val out = ArrayList<String>()
        table.appendPrefixWords(digits, out, max)
        return out
    }

    @Test
    fun prefixHitsMatchLinearReferenceOnRealTable() {
        val keys = indexMap.keys.toList()
        assertTrue("index buckets=${keys.size}", keys.size > 100_000)

        // 每 2000 个 key 取一个：key 本身（长前缀、小 run）+ 前两位（短前缀、大 run）。
        val prefixes = LinkedHashSet<String>()
        var i = 0
        while (i < keys.size) {
            prefixes.add(keys[i])
            prefixes.add(keys[i].take(2))
            i += 2000
        }
        // 单位前缀是 run 最大的一档（约 1/8 的表），最容易暴露二分起点错误。
        prefixes.add(keys.first().take(1))

        var compared = 0
        for (prefix in prefixes) {
            for (max in intArrayOf(8, 40)) {
                assertEquals(
                    "prefix=$prefix max=$max",
                    linearPrefixWords(indexMap, prefix, max),
                    prefixWords(indexTable, prefix, max),
                )
                compared++
            }
        }
        assertTrue("compared=$compared", compared > 50)

        // 证据用（不参与断言）：单位/双位前缀在真实表里的 run 长度，以及旧全表扫 vs 新二分+run 走的耗时。
        val oneDigit = keys.first().take(1)
        val oneRun = keys.count { it.startsWith(oneDigit) }
        val twoDigit = keys[keys.size / 2].take(2)
        val twoRun = keys.count { it.startsWith(twoDigit) }
        var startedAt = System.nanoTime()
        val newHits = prefixWords(indexTable, oneDigit, 40)
        val newUs = (System.nanoTime() - startedAt) / 1_000
        startedAt = System.nanoTime()
        val oldHits = linearPrefixWords(indexMap, oneDigit, 40)
        val oldUs = (System.nanoTime() - startedAt) / 1_000
        assertEquals(oldHits, newHits)
        println(
            "E7: prefix='$oneDigit' hits=${newHits.size} runKeys=$oneRun buckets=${keys.size} " +
                "new=${newUs}us old=${oldUs}us | prefix='$twoDigit' runKeys=$twoRun"
        )
    }

    @Test
    fun emptyPrefixYieldsNothing() {
        assertEquals(emptyList<String>(), prefixWords(indexTable, "", 40))
        assertEquals(emptyList<String>(), linearPrefixWords(indexMap, "", 40))
    }

    @Test
    fun overlongPrefixYieldsNothing() {
        // 比表里任何 key 都长：二分落到 keys.size，一个都不该回退成「整桶」。
        val overlong = "9".repeat(NineKeyCandidateRules.MAX_DIGITS + 2)
        assertEquals(emptyList<String>(), prefixWords(indexTable, overlong, 40))
        assertEquals(emptyList<String>(), linearPrefixWords(indexMap, overlong, 40))

        val longestKey = indexMap.keys.maxByOrNull { it.length }!!
        assertEquals(emptyList<String>(), prefixWords(indexTable, longestKey + "9", 40))
    }

    @Test
    fun bucketBoundaryStopsAtPrefixRunEnd() {
        val table = NineKeyTable.of(
            sequenceOf(
                "2" to "爱",
                "22" to "爸爸",
                "222" to "抱抱",
                "29" to "宝宝",
                "3" to "的",
            )
        )
        val reference = table.asMap()
        // key 长度降序优先：222(抱) > 22(爸) > 29(宝)；精确桶 "2" 自己不进前缀结果。
        assertEquals(listOf("抱", "爸", "宝"), prefixWords(table, "2", 40))
        assertEquals(linearPrefixWords(reference, "2", 40), prefixWords(table, "2", 40))
        // 只有精确桶、没有更长的 key：空，且不越界到 "3"。
        assertEquals(emptyList<String>(), prefixWords(table, "29", 40))
        assertEquals(emptyList<String>(), prefixWords(table, "3", 40))
        // 只取更长 key 的词前 [digits.length] 个字：`22` 从 `222 -> 抱抱` 取到的是两位「抱抱」。
        assertEquals(listOf("抱抱"), prefixWords(table, "22", 40))
        assertEquals(linearPrefixWords(reference, "22", 40), prefixWords(table, "22", 40))
    }

    @Test
    fun missingPrefixInsideSortOrderYieldsNothing() {
        val table = NineKeyTable.of(sequenceOf("23" to "啊", "25" to "吧"))
        val reference = table.asMap()
        // "24" 在排序上落在 23 与 25 之间，但没有任何 key 以它开头。
        assertEquals(emptyList<String>(), prefixWords(table, "24", 40))
        assertEquals(linearPrefixWords(reference, "24", 40), prefixWords(table, "24", 40))

        // 真实表里同样成立：找一位「22..99 中不存在的两位前缀」，二分与线性都必须是空。
        val presentTwoDigit = HashSet<String>(64)
        var last = ""
        for (key in indexMap.keys) {
            val two = key.take(2)
            if (two != last) {
                presentTwoDigit.add(two)
                last = two
            }
        }
        val missing = (22..99).map { it.toString() }.firstOrNull { it !in presentTwoDigit }
        requireNotNull(missing) { "every two-digit prefix exists; test assumption broken" }
        assertEquals(emptyList<String>(), prefixWords(indexTable, missing, 40))
        assertEquals(linearPrefixWords(indexMap, missing, 40), prefixWords(indexTable, missing, 40))
    }

    @Test
    fun diagnosticsReportsRealBucketShape() {
        val index = indexTable
        val full = File(pinyinDir(), "t9-full.txt").bufferedReader().useLines { lines ->
            NineKeyFull.parse(lines)
        }
        val snapshot = NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY, index, NineKeyTable.EMPTY,
            NineKeyTable.EMPTY, full, NineKeyAll.EMPTY
        )
        val text = NineKeyLexicon.diagnostics(snapshot)
        println("P2 diagnostics:\n$text")
        assertTrue(text.startsWith("nine-key lexicon diagnostics"))

        val indexLine = text.lineSequence().first { it.startsWith("index") }
        val buckets = number(indexLine, "buckets")
        val words = number(indexLine, "words")
        val maxBucket = number(indexLine, "max")
        val average = Regex("avg=([0-9.]+)").find(indexLine)!!.groupValues[1].toDouble()

        // 桶形态：20 万桶、80 万词；每桶不超过 MAX_WORDS_PER_KEY，平均桶长介于 1 与上限之间。
        assertTrue("index buckets=$buckets", buckets > 100_000)
        assertTrue("index words=$words", words > 100_000)
        assertTrue("index avg=$average", average >= 1.0 && average <= NineKeyCandidateRules.MAX_WORDS_PER_KEY.toDouble())
        assertTrue("index max=$maxBucket", maxBucket in 1..NineKeyCandidateRules.MAX_WORDS_PER_KEY)
        assertTrue("max >= avg", maxBucket >= average)

        // full 表同名字段齐全，且 total 至少覆盖 index。
        assertTrue(text.lineSequence().any { it.startsWith("full") && it.contains("words=") })
        val totalLine = text.lineSequence().first { it.startsWith("total") }
        assertTrue("total words", number(totalLine, "words") >= words)
        assertTrue(text.lineSequence().any { it.startsWith("all") })

        // 未加载时不抛异常，给出可读状态；这是 prewarm 之前唯一的合法返回值。
        assertEquals(
            "nine-key lexicon: not loaded",
            NineKeyLexicon.diagnostics(null as NineKeyLexicon.Snapshot?),
        )
    }

    /**
     * E7.1：`byLength` 的结构不变量 —— 每个 key 恰好出现一次、组内下标升序、槽位与 key 长度
     * 一致；顺带打印「表构建时多做多少工作」（同一份 20 万键重建一次倒排索引的成本与常驻字节）。
     */
    @Test
    fun lengthGroupsAreCompleteAndCheapToBuild() {
        val keys = indexMap.keys.toList()
        val groups = indexTable.byLength
        assertEquals(NineKeyCandidateRules.MAX_DIGITS + 1, groups.size)
        var total = 0
        for (length in groups.indices) {
            val group = groups[length]
            total += group.size
            var previous = -1
            for (index in group) {
                assertTrue("length=$length index=$index not ascending", index > previous)
                previous = index
                assertEquals("slot=$length index=$index", length, keys[index].length)
            }
        }
        assertEquals("every key appears exactly once", keys.size, total)

        // 与 of() 里那次完全相同的两次扫描，跑在真实的 20 万键上（取 20 次最小值去掉 JIT 冷启动）。
        val keyArray = keys.toTypedArray()
        var bestNs = Long.MAX_VALUE
        repeat(20) {
            val startedAt = System.nanoTime()
            NineKeyTable.lengthBuckets(keyArray)
            bestNs = minOf(bestNs, System.nanoTime() - startedAt)
        }
        val bytes = 4L * keyArray.size + 16L * groups.size
        println(
            "E7.1: byLength keys=${keyArray.size} nonEmptyGroups=${groups.count { it.isNotEmpty() }} " +
                "bytes=$bytes build=${bestNs / 1_000_000.0}ms/table"
        )
        // 停手线（任务给定）：多出来的构建工作 < 50ms、常驻 < 2MB，实测约 1ms / 0.8MB。
        assertTrue("build=${bestNs / 1_000_000.0}ms exceeds 50ms", bestNs < 50_000_000L)
        assertTrue("bytes=$bytes exceeds 2MB", bytes < 2L * 1024 * 1024)
    }

    /**
     * E7.1：真实表上的抽样比对 —— 每 2000 个 key 取一个（与上面那条同样的密度），用它的整键 /
     * 前两位 / 前一位做前缀，max 覆盖单位键真正走的 2 条（[NineKeyCandidateRules.SINGLE_DIGIT_WORD_LIMIT]）
     * 与键盘实际的上限 32（[NineKeyCandidateRules.MAX_CANDIDATES]），逐条断言列表（含顺序）与线性
     * 参照相同。线性参照按 (prefix, max) 缓存，否则 202 次「单位前缀 = 同一个数字」的整表扫描白跑。
     */
    @Test
    fun prefixHitsMatchLinearReferenceOnDenseSample() {
        val keys = indexMap.keys.toList()
        assertTrue("index buckets=${keys.size}", keys.size > 100_000)
        val reference = HashMap<Pair<String, Int>, List<String>>()
        var compared = 0
        var mismatch = 0
        var i = 0
        while (i < keys.size) {
            val prefixes = arrayOf(keys[i], keys[i].take(2), keys[i].take(1))
            for (prefix in prefixes) {
                for (max in intArrayOf(
                    NineKeyCandidateRules.SINGLE_DIGIT_WORD_LIMIT,
                    NineKeyCandidateRules.MAX_CANDIDATES
                )) {
                    val expected = reference.getOrPut(prefix to max) {
                        linearPrefixWords(indexMap, prefix, max)
                    }
                    val actual = prefixWords(indexTable, prefix, max)
                    if (expected != actual) mismatch++
                    assertEquals("sample=$i prefix=$prefix max=$max", expected, actual)
                    compared++
                }
            }
            i += 2000
        }
        assertTrue("compared=$compared", compared >= 500)
        assertEquals(0, mismatch)
    }

    /**
     * E7.1：单位前缀（`2` → 25,964 个 key）不再扫整段 run。
     *
     * 用计数器而不是时间证明：旧实现每个单位前缀要调 25,965 次 `String.startsWith`
     * （run 内每个 key 一次 + 越界的收尾一次），新实现从最长长度往下、每组二分一次，只碰命中项。
     * 上限取 `4 * max + 2 * 命中的长度组数`（每组的二分收尾至多一次空调用，重复前缀会多走几项）。
     */
    @Test
    fun singleDigitPrefixSkipsTheLongRun() {
        indexTable.prefixCache.clear()
        val digits = indexMap.keys.first().take(1)
        val runKeys = indexMap.keys.count { it.startsWith(digits) }
        assertTrue("run keys=$runKeys", runKeys > 20_000)
        val longerGroups = indexTable.byLength.indices.count {
            it > digits.length && indexTable.byLength[it].isNotEmpty()
        }

        for (max in intArrayOf(
            NineKeyCandidateRules.SINGLE_DIGIT_WORD_LIMIT,
            8,
            32,
            40
        )) {
            // 共享表可能被前面的用例预热过；清空缓存让这次调用走真实扫描路径。
            indexTable.prefixCache.clear()
            indexTable.startsWithCalls.set(0)
            val actual = prefixWords(indexTable, digits, max)
            val calls = indexTable.startsWithCalls.get()
            assertEquals(
                "prefix=$digits max=$max",
                linearPrefixWords(indexMap, digits, max),
                actual,
            )
            val budget = 4 * max + 2 * longerGroups
            assertTrue(
                "startsWith calls=$calls over budget=$budget (old=${runKeys + 1})",
                calls <= budget,
            )
            println(
                "E7.1: prefix='$digits' max=$max hits=${actual.size} " +
                    "startsWith=$calls old=${runKeys + 1} budget=$budget"
            )
        }

        // 最紧的一档：单键路径只取 2 条，调用次数是个位数量级（旧 25,965），至少两个数量级的差。
        indexTable.prefixCache.clear()
        indexTable.startsWithCalls.set(0)
        prefixWords(indexTable, digits, NineKeyCandidateRules.SINGLE_DIGIT_WORD_LIMIT)
        val singleKeyCalls = indexTable.startsWithCalls.get()
        assertTrue("single-key startsWith=$singleKeyCalls", singleKeyCalls <= 64)
        assertTrue(
            "single-key startsWith=$singleKeyCalls vs old=${runKeys + 1}",
            singleKeyCalls * 100 < runKeys,
        )
    }

    private fun number(line: String, field: String): Int =
        Regex("$field=(\\d+)").find(line)!!.groupValues[1].toInt()
}
