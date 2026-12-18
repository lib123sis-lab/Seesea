/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.fcitx.fcitx5.android.input.ninekey.NineKeyReadingShape
import org.junit.Assert.*
import org.junit.Test

class NineKeyDailyRecallTest {
    @Test fun deduplicatesKeepsOriginalOrderAndRejectsBrokenRows() {
        val full = NineKeyFull.parse(
            sequenceOf("64426=拟好|ni'hao|你好|ni'hao"),
            sequenceOf("你好\tni'hao", "你好\tni'hao", "你号\tni'hao", "坏词\thuai", "坏例\thuai'9")
        )
        assertEquals(listOf("拟好", "你好", "你号"), full.exactEntries("64426").map { it.first })
        assertEquals(listOf("你好", "你号"), full.dailyShortWords("64"))
        assertNull(full.pinyinOf("坏词"))
        assertNull(full.pinyinOf("坏例"))
        val empty = NineKeyTable.EMPTY
        val fallback = NineKeyCandidateRules.shorthandFallback("64", empty, empty, empty, empty, full)
        assertEquals(listOf("你好", "你号"), fallback)
    }

    @Test fun anAdditionalPronunciationDoesNotEraseAnotherReading() {
        val full = NineKeyFull.parse(
            sequenceOf("94269264=朝阳|zhao'yang"),
            sequenceOf("朝阳\tchao'yang")
        )
        assertEquals("zhao'yang", full.exactEntries("94269264").single().second)
        assertEquals("chao'yang", full.exactEntries("24269264").single().second)
    }

    @Test fun everydayChoiceRespectsExactWordsAndNeverRestoresFilteredItems() {
        val full = NineKeyFull.parse(sequenceOf("64426=拟好|ni'hao"), sequenceOf("你好\tni'hao"))
        val raw = listOf("甲", "乙", "丙", "你好")
        assertEquals(listOf("甲", "乙", "你好", "丙"), full.surfaceDailyChoice("64", raw))

        val sameKey = NineKeyFull.parse(sequenceOf("64=你|ni"), sequenceOf("你好\tni'hao"))
        val exactLeader = listOf("你", "乙", "丙", "你好")
        assertEquals("你", sameKey.surfaceDailyChoice("64", exactLeader).first())
        assertEquals(raw, full.surfaceDailyChoice("65", raw))
        val filtered = raw.dropLast(1) + "丁"
        assertEquals(filtered, full.surfaceDailyChoice("64", filtered))
    }

    @Test fun shippedDailyRowsRoundTripThroughFullAndShortCodes() {
        val assets = sequenceOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        val daily = File(assets, "dictionaries/daily-vocabulary.tsv").readLines().drop(1)
        val full = File(assets, "usr/share/fcitx5/pinyin/t9-full.txt").useLines {
            NineKeyFull.parse(it, daily.asSequence())
        }
        val index = File(assets, "usr/share/fcitx5/pinyin/t9-index.txt").useLines {
            NineKeyCandidateRules.parseIndexTable(it)
        }
        assertEquals("duo'chang'shi'jian", full.pinyinOf("多长时间"))
        assertEquals("shao'hou'chong'shi", full.pinyinOf("稍后重试"))
        assertFalse("多长时间" in full.dailyShortWords(NineKeyCandidateRules.encodeDigits("dzsj")))
        var found = 0
        var short = 0
        var eligible = 0
        for (line in daily) {
            val (word, reading) = line.split('\t')
            assertEquals(word, reading, full.pinyinOf(word))
            val code = NineKeyCandidateRules.encodeDigits(reading)
            val words = ArrayList<String>()
            full.appendExact(code, words, null, 32)
            if (word in words && NineKeyReadingShape.fullDigits(word, full) == code) found++
            val initials = NineKeyCandidateRules.encodeDigits(reading.split('\'').map { it.first() }.joinToString(""))
            if (initials.length >= 2) {
                eligible++
                if (word in NineKeyCandidateRules.wholeInitials(index, initials, full) &&
                    NineKeyReadingShape.initialsDigits(word, full) == initials) short++
            }
        }
        println("full=$found/${daily.size} short=$short/$eligible")
        assertTrue(daily.size > 500)
        assertEquals(daily.size, found)
        assertEquals(eligible, short)
    }
}
