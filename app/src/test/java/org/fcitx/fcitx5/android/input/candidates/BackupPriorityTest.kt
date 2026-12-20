// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.ranking.JiebaPos
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BackupPriorityTest {
    @Test fun weakRemaindersStayReachableOnTheNextPage() {
        val words = listOf("去上班", "去", "去上", "去上个", "区")
        val size = BackupPriority.segmentCapacity(4, words.size) { it in 2..3 }
        assertEquals(2, size)
        assertEquals(words, words.chunked(size).flatten())
        assertEquals(5, BackupPriority.segmentCapacity(5, words.size) { it in 2..3 })
        assertEquals(4, BackupPriority.segmentCapacity(4, words.size) { it > 0 })
        assertEquals(4, BackupPriority.segmentCapacity(4, 2) { true })
    }

    @Test fun realDictionaryKeepsPartialReadingsButReducesTheirPriority() {
        JiebaPos.install { File("src/main/assets/$it").inputStream() }
        val table = NineKeyFull.fromPacked(File("src/main/assets/lexicon/full.slx")
            .inputStream().use { PackedReadings.read(it) }, emptyMap())
        table.warmPinyinIndex()
        val known = table.readyWordLookup()!!
        val long = CompositionQuality("我明天去上班", false, emptyList(), known)
        for (word in listOf("我名", "我命", "我明", "我明天去上")) {
            assertFalse(word, long.reject(word))
            assertTrue(word, long.defer(word))
        }
        for (word in listOf("我明天", "我", "我爸", "我急", "我想", "我去", "我给"))
            assertFalse(word, long.defer(word))
        val shop = CompositionQuality("沃集鲜", false, listOf("沃集鲜"), known)
        for (word in listOf("我几","我级","我集")) assertTrue(word, shop.defer(word))
        val brief = CompositionQuality("我不明白", true, emptyList(), known)
        assertTrue(brief.defer("无不明白"))
        assertFalse(brief.reject("无不明白"))
        assertFalse(brief.defer("我不明白"))
        val rest = CompositionQuality("去上班", false, emptyList(), known)
        val ban = listOf("班", "半", "版", "办")
        assertTrue(rest.weakCompletion("去上个", ban))
        assertFalse(rest.weakCompletion("去上班", ban))
        assertFalse(rest.weakCompletion("去上个", emptyList()))
        assertFalse(rest.weakCompletion("去上半", ban))
        assertFalse(CompositionQuality("去上班", false, listOf("去上个"), known).weakCompletion("去上个", ban))
        assertTrue(rest.cutsPair("去上"))
        assertTrue(rest.weakSegment("去三"))
        assertTrue(rest.weakSegment("曲三"))
        assertFalse(rest.weakSegment("上海"))
        assertTrue(rest.weakSegment("去山"))
        assertFalse(rest.weakSegment("去看"))
        assertFalse(rest.weakSegment("去玩"))
        assertFalse(rest.weakSegment("去"))
        assertTrue(CompositionQuality("去北京", false, emptyList(), known).cutsPair("去北"))
        assertFalse(CompositionQuality("北京站", false, emptyList(), known).cutsPair("北京"))
        assertFalse(rest.cutsPair("去"))
        assertFalse(rest.cutsPair("去上班"))
        assertFalse(CompositionQuality("去上班", false, listOf("去上"), known).cutsPair("去上"))
        assertTrue(brief.defer("韦镖毛鼻鲶"))
        assertFalse(brief.reject("韦镖毛鼻鲶"))
        assertFalse(brief.defer("玩不明白"))
        assertFalse(brief.defer("微博"))
        for (name in listOf("升龙咆哮", "咔咔冲刺", "啮合传递", "嘟嘟煲的蛋")) {
            val matching = CompositionQuality("你".repeat(name.length), true, emptyList(), known)
            assertFalse(name, matching.defer(name))
        }
        assertFalse(CompositionQuality("韦镖毛鼻鲶", false, emptyList(), known).defer("韦镖毛鼻鲶"))
        assertFalse(CompositionQuality("我几乎忘了", false, emptyList(), known).defer("我几"))
    }

    @Test fun originalTicketsStaySelectableEvenWithDuplicateProtectedText() {
        val words = listOf("沃集鲜","我几","我几","沃","我级","我","握")
        val tickets = listOf(-1,76,-104000,2,79,0,18)
        val ids = BackupPriority.order(words.size, { tickets[it] >= 0 }) { words[it] in setOf("我几","我级") }!!
        assertEquals(listOf(-1,2,-104000,0,18,76,79), ids.map(tickets::get))
    }

    @Test fun stablePartitionAcrossEveryShortPageAndProtectedSlot() {
        for (size in 0..7) for (mask in 0 until (1 shl size)) for (pin in -1 until size) {
            val ids = (0 until size).toList()
            val late: (Int) -> Boolean = { mask and (1 shl it) != 0 }
            val expected = ids.filter { it != pin }.sortedBy { late(it) }.toMutableList()
            if (pin >= 0) expected.add(pin, pin)
            val actual = BackupPriority.order(size, { it != pin }, late)
            assertEquals(expected, actual?.toList() ?: ids)
            if (expected == ids) assertNull(actual)
        }
    }
}
