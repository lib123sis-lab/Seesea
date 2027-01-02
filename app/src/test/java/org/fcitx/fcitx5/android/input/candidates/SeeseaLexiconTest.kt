// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import org.junit.Assert.*
import org.junit.Test

class SeeseaLexiconTest {
    @Test fun realExactSpellingsRemainAheadOfSingleCharacterFallbacks() {
        val source = File(root, "readings.tsv").useLines { SeeseaLexicon.parse(it) }
        val table = CommonReadings.build(source.rows.asSequence(), frequencies = source.scores)
        val packed = NineKeyFull.fromPacked(File(root, "full.slx").inputStream().use(PackedReadings::read), source)
        val phrases = mapOf("woqu" to "我去", "nizaihangzhouma" to "你在杭州吗", "yigebuluo" to "一个部落",
            "yiqishenghuo" to "一起生活", "hewei" to "何为", "xvyuanxing" to "许愿星")
        for (correct in listOf(false, true)) {
            for ((code, word) in phrases) {
                val matches = table.lookup(code, correct).withPackedWord(code, packed)
                val page = matches.merge(listOf("里", "好", word), false)
                assertEquals(code, word, page.first())
                assertEquals(code, 1, page.count { it == word })
            }
        }
        assertEquals("xu yuan xing", table.readingOf("许愿星", "xvyuanxing"))
    }

    @Test fun aliasFallbackDoesNotFoldDistinctVowelsOrOverrideAnExplicitSpelling() {
        val table = CommonReadings.build(sequenceOf("居民\tju'min", "去年\tqu'nian", "远方\tyuan'fang",
            "路上\tlu'shang", "女儿\tnv'er", "虚构\txu'gou", "选项\txv'gou"))
        for ((code, target) in mapOf("jvmin" to "居民", "qvnian" to "去年", "yvanfang" to "远方",
            "xvgou" to "选项", "xugou" to "虚构", "nver" to "女儿")) {
            assertEquals(code, listOf(target), table.lookup(code, false).exact)
        }
        for (code in listOf("lvshang", "nuer")) assertTrue(code, table.lookup(code, false).exact.isEmpty())
    }

    @Test fun literatureKeepsInitialsWithoutPromotingCoincidentHotwords() {
        val literary = "海伦\thai'lun\t文学·简爱\tverified-vocabulary\t1"
        val place = "海伦\thai'lun\t地名\tverified-vocabulary\t1"
        val daily = "海伦\thai'lun\t文学·简爱\tdaily-vocabulary,verified-vocabulary\t4"
        val mixed = "海伦\thai'lun\t文学·简爱,地名\tverified-vocabulary\t1"
        val packed = File(root, "full.slx").inputStream().use(PackedReadings::read)
        fun full(vararg lines: String) = NineKeyFull.fromPacked(packed, SeeseaLexicon.parse(lines.asSequence()))
        val table = full(literary)
        assertEquals(listOf("海伦"), table.dailyShortWords("45"))
        assertFalse(table.canConfirmInitials("45", "海伦"))
        for (existing in listOf(place, daily, mixed)) {
            for (merged in listOf(full(existing, literary), full(literary, existing), full(existing))) {
                assertEquals(listOf("海伦"), merged.dailyShortWords("45"))
                assertTrue(merged.canConfirmInitials("45", "海伦"))
            }
        }
    }

    @Test fun everydayPhrasesSurviveColdStartAndFullIndex() {
        val source = File(root, "readings.tsv").useLines { SeeseaLexicon.parse(it) }
        val cold = CommonReadings.build(CommonReadings.startupReadings.asSequence())
        for (table in listOf(cold,
            CommonReadings.build(source.rows.asSequence(), frequencies = source.scores))) {
            for (correct in listOf(false, true)) {
                for ((code, target) in mapOf("haodebuji" to "好的不急", "gaoshenme" to "搞什么", "yoxi" to "哟西", "yaoxi" to "哟西")) {
                    val hits = table.lookup(code, correct)
                    val noise = listOf("高什么", "好得不及", "好的布吉")
                    assertEquals(target, hits.merge(noise, false).first())
                    assertEquals(noise.first(), hits.merge(noise, true).first())
                    assertTrue(target in table.lookup(NineKeyCandidateRules.encodeDigits(code), correct).exact)
                }
                assertEquals("yo xi", table.readingOf("哟西", "yaoxi"))
                assertEquals("yao xi", table.readingOf("哟西", "92694"))
                assertEquals("yo xi", table.readingOf("哟西", "9694"))
                if (table !== cold) assertEquals(listOf("游戏", "哟西"), table.lookup("youxi", correct).exact.take(2))
            }
        }
        val matches = CommonReadings.Matches(listOf("西安"), listOf("淳安"), listOf("长沙"))
        assertEquals(listOf("西安"), matches.exactOnly().words)
    }
    @Test fun shippedReadingsPreferCompletePhrasesToWeakSplices() {
        val source = File(root, "readings.tsv").useLines { SeeseaLexicon.parse(it) }
        val priorities = File("src/main/assets/ninekey/initials-priority.txt").readLines()
        val table = CommonReadings.build(source.rows.asSequence(), priorities, source.scores)
        val hits = table.lookup("5394", true)
        assertEquals("可以", hits.exact.first())
        assertEquals("可以", table.restoreEvidence(listOf("可真好", "可以"), hits).first())
        for ((code, expected) in listOf("zgkxy" to "中国科学院", "dshzs" to "到时候再说", "wbzd" to "我不知道")) {
            val match = table.lookup(code, true)
            assertEquals(expected, match.priorityInitials.first())
            assertTrue(expected in match.abbreviated)
        }
    }

    @Test fun fourCharacterFullReadingsSurviveUnrelatedNativeHeads() {
        val source = File(root, "readings.tsv").useLines { SeeseaLexicon.parse(it) }
        val table = CommonReadings.build(source.rows.asSequence(), frequencies = source.scores)
        var checked = 0
        val noise = listOf("无关拼接", "无关", "拼接")
        for (row in source.rows) {
            val (word, spelling) = row.split('\t')
            if (word.length != 4 || spelling.count { it == '\'' } != 3) continue
            val code = spelling.replace("'", "")
            val full = table.lookup(code, false)
            assertTrue("$word ($code)", word in full.exact)
            assertTrue(word in full.merge(noise, false).take(5))
            val digits = NineKeyCandidateRules.encodeDigits(code)
            val numeric = table.lookup(digits, false)
            assertTrue("$word ($digits)", word in numeric.exact)
            assertTrue(word in numeric.merge(noise, false).take(5))
            assertEquals(noise.first(), full.merge(noise, true).first())
            checked++
        }
        assertTrue(checked > 2800)
    }

    private val root = File("src/main/assets/lexicon")
    @Test fun packedRowsAndKeysRoundTrip() {
        val packed = File(root, "full.slx").inputStream().use { PackedReadings.read(it) }
        assertTrue(packed.words.size > 219000)
        var previous = ""
        val seen = mutableSetOf<String>()
        for (i in packed.keys.indices) {
            val key = packed.keys[i]
            assertTrue(key > previous)
            assertEquals(0, packed.compare(i, key))
            assertTrue(packed.compare(i, previous) > 0)
            assertEquals(0, packed.compare(i, key.take(2), true))
            previous = key
            seen.clear()
            for (row in packed.offsets[i] until packed.offsets[i+1]) {
                val word = packed.words[row]
                val py = packed.readings[row]
                assertTrue(word.isNotEmpty() && py.isNotEmpty())
                assertEquals(word.hashCode(), packed.wordHash(row))
                assertTrue(packed.sameWord(row, row))
                assertTrue(seen.add("$word:$py"))
            }
        }
    }
    @Test fun packedLookupMatchesEveryOriginalSpellingAndLegacyAlias() {
        val packed = File(root, "full.slx").inputStream().use { PackedReadings.read(it) }
        val table = NineKeyFull.fromPacked(packed, emptyMap())
        val src = File("src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt")
        val old = src.useLines { NineKeyFull.parse(it) }
        assertTrue(table.approximateBytes() * 2 < old.approximateBytes())
        assertTrue(table.warmPinyinIndex() >= old.warmPinyinIndex())
        println("SLX1 retained estimate excluding reverse slots: old=${old.approximateBytes()} new=${table.approximateBytes()}")
        src.forEachLine { line ->
            if ('=' in line) {
                val code = line.substringBefore('=')
                val hits = table.exactEntries(code)
                assertTrue(code, hits.containsAll(old.exactEntries(code)))
            }
        }
        for (i in 0 until table.wordCount) {
            val word = table.wordAt(i)
            assertNotNull(word, table.pinyinOf(word))
        }
        assertTrue("满意" in table.spelledWords("manyi", 32))
        assertTrue("沃集鲜" in table.spelledWords("wojixian", 32))
        val order = org.fcitx.fcitx5.android.input.candidates.horizontal.FullSpellingOrder
        for ((code, head, expected) in listOf(Triple("yigebuluo", "一哥部落", "一个部落"),
            Triple("yigexuexiao", "一哥学校", "一个学校"),
            Triple("lianggebuluo", "两个不落", "两个部落"))) {
            val ranked = order.apply(code, arrayOf(head, expected), intArrayOf(0, 8),
                emptyList(), { table.spelledWords(it, 32) }, { false })
            assertEquals(code, expected, ranked.first[0])
            assertEquals(code, 8, ranked.second[0])
        }
    }

    @Test fun invalidHeaderTruncatedOrCorruptNeverPublishes() {
        val bytes = File(root, "full.slx").readBytes()
        for (data in listOf(bytes.copyOf(12), bytes.copyOf(bytes.size - 1), bytes.clone().apply { this[32]++ })) {
            assertTrue(runCatching { PackedReadings.read(data.inputStream()) }.isFailure)
        }
    }
    @Test fun commonRowsKeepVariantsAndDailyShortcuts() {
        val source = File(root, "readings.tsv").useLines { SeeseaLexicon.parse(it) }
        assertTrue("先别着急" in source.daily["9295"].orEmpty())
        val table = CommonReadings.build(source.rows.asSequence(), frequencies = source.scores)
        for ((code, word) in listOf("manyi" to "满意", "xianbzj" to "先别着急", "9426295" to "先别着急")) {
            assertTrue("$word $code", word in table.lookup(code, false).words)
        }
    }
    @Test fun frequencyCannotDisplaceAnExistingHeadOrRepeatCandidates() {
        val scores = mapOf("二" to 1, "三" to 10)
        assertEquals(listOf("一","三","二"), SharedCandidateOrder.exact(listOf("一","二","三"),scores))
        assertEquals(listOf("一","三","二"), SharedCandidateOrder.supplement(listOf("一"),listOf("二","三","一","二"),scores))
    }
}
