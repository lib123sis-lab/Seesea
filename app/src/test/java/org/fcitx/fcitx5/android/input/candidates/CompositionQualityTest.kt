// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class CompositionQualityTest {
    @Test fun incompleteBoundaryCannotBePromotedAgain() {
        val q = filter("我明天去上班")
        assertTrue(q.defer("我明天去上"))
        assertFalse(q.reject("我明天去上"))
        assertFalse(q.defer("我明天"))
        assertEquals(3, q.prefixSlot(listOf("我明天去上班", "握", "我明天去上", "我明天")) { true })
        val words = setOf("我想", "我想去", "我先", "北京")
        val other = CompositionQuality("我想去北京", false, listOf("我像"), words::contains)
        assertTrue(other.defer("我相"))
        for (word in listOf("我想去", "我先", "我像", "我爸", "我想去北京")) assertFalse(other.defer(word))
    }

    private val dictionary = setOf("三文鱼", "事务员", "税务局", "一个不落", "青春", "明天", "上班", "上海", "明白")
    private fun filter(head: String, initials: Boolean = false, exact: Boolean = true) =
        CompositionQuality(head, initials, if (exact) listOf(head) else emptyList(),
            dictionary::contains, { it == "我在西安" })

    @Test fun danglingAbbreviationsAndRealWords() {
        val short = filter("三文鱼", true)
        for (word in listOf("上网一", "思维与", "食物也", "视为一")) assertTrue(word, short.reject(word))
        for (word in listOf("三文鱼", "事务员", "税务局", "上", "四万亿", "上万元")) assertFalse(word, short.reject(word))
        assertTrue(filter("我不明白", true).reject("我爸妈不"))
        assertFalse(filter("我不明白", true).reject("玩不明白"))
    }

    @Test fun exactVersusCompetingSplices() {
        val quantity = filter("一个部落", exact = false)
        assertTrue(quantity.reject("一各部落"))
        assertTrue(quantity.reject("以各部落"))
        assertFalse(quantity.reject("一个不落"))
        val shop = filter("沃集鲜")
        for (word in listOf("我既西安", "我极限", "我迹象")) assertTrue(word, shop.reject(word))
        for (word in listOf("我在西安", "我", "沃", "沃集")) assertFalse(word, shop.reject(word))
        assertTrue(filter("挺青春的").reject("庭青春的"))
    }

    @Test fun freeSentenceKeepsAttestedChangesAndPrefixes() {
        val sentence = filter("我明天去上班", exact = false)
        for (word in listOf("我明天去三", "我明天去山", "我明天去上斑")) assertTrue(word, sentence.reject(word))
        for (word in listOf("我明天", "我明天去上班", "我明天去上海", "我明天去开会", "我", "🙂"))
            assertFalse(word, sentence.reject(word))
    }

    @Test fun preferActualPrefixAndProtectHomophones() {
        val sentence = filter("我想去北京", exact = false)
        val words = listOf("我想去北京", "我项", "我想", "我想去")
        assertEquals(3, sentence.prefixSlot(words) { it != 2 })
        assertNull(sentence.prefixSlot(words) { it == 1 })
        assertTrue(sentence.reject("我先去被"))
        assertFalse(sentence.reject("我想去"))
    }

    @Test fun packedReadingsRetainAlternatives() {
        val packed = java.io.File("src/main/assets/lexicon/full.slx").inputStream().use { PackedReadings.read(it) }
        val table = NineKeyFull.fromPacked(packed, emptyMap())
        table.warmPinyinIndex()
        val known = requireNotNull(table.readyWordLookup())
        val shop = CompositionQuality("沃集鲜", false, listOf("沃集鲜"), known) { false }
        for (word in listOf("我既西安", "我极限", "我迹象", "我及")) assertTrue(word, shop.reject(word))
        for (word in listOf("我喜欢", "我继续", "我知道", "我明白", "我希望")) assertFalse(word, shop.reject(word))
        for ((head, alternative) in listOf("颜色反应" to "焰色反应", "天地一直" to "天地一掷",
            "玫瑰花香" to "玫瑰花箱")) {
            assertFalse(alternative, CompositionQuality(head, false, listOf(head), known) { false }.reject(alternative))
        }
        val long = CompositionQuality("我明天去上班", false, emptyList(), known) { false }
        assertTrue(long.reject("我明天去上斑"))
        assertFalse(long.reject("我明天去上海"))
        val brief = CompositionQuality("我不明白", true, emptyList(), known) { false }
        assertTrue(brief.reject("我爸妈不"))
        assertFalse(brief.reject("玩不明白"))
    }

    @Test fun keepsTicketsIncludingProtectedDuplicatesAndLateEntries() {
        val words = listOf("我不明白", "我爸妈不") + List(30) { "我" } + listOf("我爸妈不", "我爸妈不")
        val order = filter("我不明白", true).indices(words) { it != 1 }!!
        assertEquals((0..31).toList(), order.toList())
    }
}
