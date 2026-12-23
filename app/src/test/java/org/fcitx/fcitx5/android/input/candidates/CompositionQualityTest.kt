// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class CompositionQualityTest {
    @Test fun shortAlternativesNeedEvidenceAcrossTheJoin() {
        val indexed = setOf("手势", "陈醋", "粗暴", "白醋", "白菜", "三文鱼", "上万元")
        fun weak(head: String, word: String, initials: Boolean = false, known: Set<String> = indexed) =
            CompositionQuality(head, initials, listOf(head), known::contains) { false }
                .weakShortAlternative(word, known::contains)
        assertTrue(weak("手势舞", "手食物"))
        assertTrue(weak("陈醋包", "成粗暴"))
        assertFalse(weak("陈醋包", "成粗暴", known = indexed + "成粗暴"))
        assertTrue(weak("白醋白菜", "伯卒伯才"))
        assertTrue(weak("三文鱼", "是谁一", true))
        assertFalse(weak("三文鱼", "上万元", true))
        assertFalse(weak("白醋包", "白菜包"))
    }

    @Test fun classifiersKeepAttestedAlternatives() {
        assertTrue(filter("一张照片").defer("一章照片"))
        assertTrue(filter("一杯咖啡").defer("一悲咖啡"))
        assertFalse(filter("一杯咖啡").defer("一杯咖啡"))
        assertFalse(CompositionQuality("一张照片", false, listOf("一章照片"), { false }).defer("一章照片"))
    }

    @Test fun previewRejectsStaleQuestionAndErasedSuffix() {
        val pending = org.fcitx.fcitx5.android.input.preedit.PendingSpelling
        assertTrue(pending.behind("zhsuanchenggongma", "zhsuancheng"))
        assertTrue(pending.behind("mawanyi", "mawanyier", "mawanyier"))
        assertFalse(pending.behind("mawanyi", "mawanyi", "mawanyier"))
        assertFalse(pending.behind("", "mawanyi"))
    }

    @Test fun conversationalQuestionsPreferUsefulPrefixesOverUnattestedJoins() {
        val tags = mapOf("晚上" to "t", "吃" to "v", "喝" to "vg", "买" to "v", "去" to "v")
        fun weak(head: String, other: String) = filter(head).weakQuestionBackup(other, tags::get)
        assertTrue(weak("今天晚上吃啥", "今天晚上刺杀"))
        assertTrue(weak("明天晚上喝啥", "明天晚上河沙"))
        assertTrue(weak("你想买啥", "逆向买啥"))
        assertTrue(weak("你想买啥", "尼向麦沙"))
        assertTrue(weak("你想买啥", "你像买啥"))
        assertFalse(weak("你想买啥", "你要买啥"))
        assertFalse(weak("你想买啥", "他想买啥"))
        assertTrue(weak("你想去哪", "倪巷去拿"))
        assertFalse(weak("你想买啥", "你想卖吗"))
        assertFalse(weak("你想去哪", "你想去拿"))
        assertFalse(weak("今天晚上吃啥", "今天晚上"))
        assertFalse(weak("今晚吃啥", "今晚痴傻"))
        assertFalse(weak("今天晚上吃饭", "今天晚上吃啥"))
        for (q in listOf(CompositionQuality("你想买啥", false, listOf("逆向买啥"), { false }),
                CompositionQuality("你想买啥", false, emptySet(), { true }),
                CompositionQuality("你想买啥", false, emptySet(), { false }, { true }),
                filter("你想买啥", initials = true))) {
            assertFalse(q.weakQuestionBackup("逆向买啥", tags::get))
        }
    }

    @Test fun verifiedPredicateOutranksUnsupportedPairsWithoutDeletingChoices() {
        val classical = filter("将奈之何")
        assertTrue(classical.defer("将乃至和"))
        assertTrue(classical.defer("将来之和"))
        assertFalse(classical.defer("将奈之何"))
        assertFalse(classical.defer("将来"))
        val order = listOf("常觉亏欠", "长角奎前", "猖獗亏欠", "常", "猖獗")
        val quality = filter(order.first())
        val ids = BackupPriority.order(order.size, { it > 0 }, { quality.defer(order[it]) })
        assertNotNull(ids)
        assertEquals(listOf(0, 3, 4, 1, 2), ids!!.toList())
        for (word in order) assertFalse(quality.reject(word))
        assertFalse(filter("常觉亏欠", exact = false).weakSplice("长角奎前"))
        assertFalse(CompositionQuality("常觉亏欠", false, listOf("常觉亏欠"), { true }).weakSplice("猖獗亏欠"))
        assertFalse(CompositionQuality("常觉亏欠", false, listOf("常觉亏欠"), { false }, { true }).weakSplice("长角奎前"))
    }
    @Test fun colloquialCompletionsRemainSelectableBehindSupportedChoices() {
        for ((head, other, predicate) in listOf(
            Triple("我不明白", "玩不明白", "明白"), Triple("我不明白", "我便明白", "明白"),
            Triple("你不清楚", "弄不清楚", "清楚"), Triple("他没看见", "她没看见", "看见")
        )) {
            val q = CompositionQuality(head, true, emptyList(), { it == predicate }, { false })
            assertEquals(other, other == "我便明白", q.speculativeInitial(other))
            assertFalse(q.reject(other))
            assertFalse(q.speculativeInitial(head))
            assertFalse(CompositionQuality(head, true, listOf(other), { true }).speculativeInitial(other))
            assertFalse(CompositionQuality(head, true, emptyList(), { true }).speculativeInitial(other))
            assertFalse(CompositionQuality(head, false, emptyList(), { it == predicate }).speculativeInitial(other))
            assertFalse(CompositionQuality(head, true, emptyList(), { it == predicate }, { true }).speculativeInitial(other))
        }
    }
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

    @Test fun shortModalPrefersARealNativePrefix() {
        val q = filter("我想睡觉", exact = false)
        val words = listOf("我想睡觉", "我相", "我想", "我")
        assertEquals(2, q.prefixSlot(words) { true })
        assertNull(q.prefixSlot(words) { it != 2 })
    }

    @Test fun previewSurvivesRapidDeleteAndRetypeWithoutMaskingOtherSessions() {
        val echo = org.fcitx.fcitx5.android.input.preedit.PendingSpelling
        val old = "womingtianqushangban"
        val erased = echo.erasedSource(old, "")
        assertEquals(old, echo.erasedSource(old.dropLast(1), erased))
        val replacement = old.dropLast(3) + "hai"
        for (n in 0..old.length) assertTrue(echo.behind(replacement, old.take(n), erased))
        assertTrue(echo.behind(old.dropLast(2), old, erased))
        assertFalse(echo.behind(old.dropLast(2), old.dropLast(2), erased))
        assertFalse(echo.behind(replacement, replacement, erased))
        assertFalse(echo.behind(old, old, erased))
        assertFalse(echo.behind(replacement, "woxiang", erased))
        assertFalse(echo.behind("", old, erased))
        assertEquals(replacement, echo.erasedSource(replacement, erased))
    }

    @Test fun coldStartWaitsOnlyForMatchingPrefixes() {
        val typed = "womingtianqushangban"
        val echo = org.fcitx.fcitx5.android.input.preedit.PendingSpelling
        for (i in 0 until typed.length) assertTrue(echo.behind(typed, typed.take(i)))
        assertFalse(echo.behind(typed, typed))
        assertFalse(echo.behind(typed, "woxiang"))
        assertFalse(echo.behind("wo", typed))
        assertFalse(echo.behind("", ""))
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
