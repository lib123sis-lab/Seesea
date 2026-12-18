// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class NineKeyChoicePolicyTest {
    @Test fun sameDigitsUsePriorWordOnlyAmongAvailableReadings() {
        val choices = listOf("静安", "纪念", "几年")
        fun winner(prev: String) = NineKeyChoicePolicy.contextWord(prev, choices) { _, _ -> 0.0 }
        assertEquals("纪念", winner("值得"))
        assertEquals("几年", winner("再过"))
        assertEquals("静安", winner("上海"))
        assertEquals(null, winner("其他"))
        assertEquals(null, winner("预期"))
    }

    private val policy = NineKeyChoicePolicy

    @Test fun longPairDoesNotDisplaceExactLeaderOrDuplicateExistingResults() {
        val words = listOf("船歌", "穿个", "船", "床单")
        assertEquals(listOf("船歌", "床单", "穿个", "船"),
            policy.reserveLongPairs(words, listOf("床单"), true))
        assertSame(words, policy.reserveLongPairs(words, emptyList(), false))
        assertEquals(listOf("创建", "窗帘", "碧桃公路", "船歌"),
            policy.reserveLongPairs(listOf("碧桃公路", "创建", "船歌"), listOf("创建", "窗帘"), false))
        assertEquals(listOf("床单", "船歌"),
            policy.reserveLongPairs(listOf("床单", "船歌"), listOf("床单"), true))
    }


    @Test fun uniqueFiveCharacterMixedReadingCanDisplaceOnlyAShortPrefixAtSixDigits() {
        val match = CommonReadings.NONE.copy(abbreviated = listOf("我想喝奶茶"))
        val words = listOf("我", "我想喝奶茶")
        assertEquals(words.reversed(), policy.retainMixed(words, match, 6, null))
        val ambiguous = match.copy(abbreviated = listOf("我想喝奶茶", "我喜欢奶茶"))
        assertEquals(words, policy.retainMixed(words, ambiguous, 6, null))
        val complete = listOf("我姨妈", "我想喝奶茶")
        assertEquals(complete, policy.retainMixed(complete, match, 6, null))
    }

    @Test fun mixedWholeRunLeadsOnFirstFrameAndAfterEqualLengthSentenceRefresh() {
        val table = CommonReadings.build(sequenceOf(
            "先不着急\txian'bu'zhao'ji", "先别着急\txian'bie'zhao'ji",
            "中华人民共和国\tzhong'hua'ren'min'gong'he'guo"
        ))
        val code = "9426295"
        val hits = table.lookup(code, false)
        val words = listOf("下马威廉") + hits.abbreviated
        val first = policy.retainMixed(words, hits, code.length, null)
        assertEquals(listOf("先不着急", "先别着急"), first.take(2))
        assertEquals("xian b z j", table.previewSpelling(first.first(), code))
        val refreshed = policy.retainMixed(listOf(first.first(), "下马威廉", "下"), hits, code.length, first.first())
        assertEquals(first.take(2), refreshed.take(2))
        val attested = CandidateVariantCollapse.attested(refreshed, code, table)
        assertEquals(first.take(2), CandidateVariantCollapse.collapse(refreshed, attested = attested).take(2))
        assertEquals("先别着急", policy.retainMixed(words, hits, code.length, "先别着急").first())
        assertEquals(words, policy.retainMixed(words, hits, code.length, null) { true })
        val visible = hits.excluding(setOf("先不着急"))
        assertEquals(listOf("先别着急", "下马威廉"),
            policy.retainMixed(words.dropLast(2) + visible.abbreviated, visible, code.length, "先不着急"))

        val longCode = "94664476444"
        val longHits = table.lookup(longCode, false)
        val result = policy.retainMixed(listOf("中华") + longHits.abbreviated, longHits, longCode.length, null)
        assertEquals("中华人民共和国", result.first())
        assertEquals("zhong h r m g h g", table.previewSpelling(result.first(), longCode))
    }

    @Test fun crowdedInitialBucketRetainsChoicesBeyondTheStrip() {
        val front = listOf("晚上", "舟山", "早上", "小区", "医生", "原神", "一起", "注释")
        val learned = listOf("晚上", "舟山", "早上", "行驶", "现实", "形式", "西施")
        val result = policy.reserveLearned(front + listOf("音频", "行驶"), learned)
        assertEquals(front + learned.drop(3) + "音频", result)
    }

    @Test fun timeOnlyBreaksRealGreetingTies() {
        val greetings = listOf("早上好", "晚上好")
        assertEquals("晚上好", policy.greeting(greetings) { 19 })
        assertEquals("早上好", policy.greeting(greetings) { 7 })
        assertNull(policy.greeting(greetings) { 13 })
        assertNull(policy.greeting(greetings.take(1)) { error("clock not needed") })
    }

    @Test fun learnedHomophonesStayTogetherAfterFrontChoices() {
        val head = (1..8).map { it.toString() }
        assertEquals(head + listOf("曹操", "操场", "长安"),
            policy.reserveLearned(head + listOf("长安", "操场"), listOf("1", "曹操", "操场", "曹操")))
    }

    @Test fun mixedReadingBeatsUnverifiedChainButNotExplicitOrLearnedReadings() {
        val hits = CommonReadings.Matches(emptyList(), listOf("绍兴", "前夕"), emptyList())
        assertEquals("绍兴", policy.choose("74269", "如果不内务", hits, null, null, false))
        assertEquals("前夕", policy.choose("74269", "如果不内务", hits, null, "前夕", false))
        assertNull(policy.choose("74269", "如果不内务", hits, null, null, true))
        assertNull(policy.choose("74269", "前夕", hits, null, null, false))
        assertNull(policy.choose("74269", "如果不内务", hits.copy(abbreviated = hits.abbreviated + "如果不内务"), null, null, false))
    }

    @Test fun trustedInitialsCanBeatUnattestedShortPair() {
        val hits = CommonReadings.Matches(emptyList(), listOf("人工智能"), emptyList(), listOf("人工智能"))
        assertEquals("人工智能", policy.choose("7496", "私我", hits, null, null, false))
        assertNull(policy.choose("7496", "私我", hits, null, null, true))
    }

    @Test fun ambiguousDigitsKeepEmojiAvailableButBehindText() {
        val (words, ids) = EmojiSlot.pin(arrayOf("晚上", "🤣", "早上"), intArrayOf(1, 2, 3), false)
        assertEquals(listOf("晚上", "早上", "🤣"), words.toList())
        assertArrayEquals(intArrayOf(1, 3, 2), ids)
        assertNull(policy.semanticEmoji("97"))
        assertEquals("🤣", policy.semanticEmoji("942674"))
    }

    @Test fun contextOnlyPromotesMatchingWords() {
        fun best(prev: String, words: List<String>) = policy.contextWord(prev, words) { _, _ -> 0.0 }
        val choices = listOf("大量", "大疆")
        assertEquals("大疆", best("无人机", choices))
        assertEquals("大量", best("需要", choices))
        assertNull(best("无人机", listOf("大量", "大良")))
        assertEquals("早上", best("明天", listOf("早上", "晚上")))
        assertEquals("晚上", best("今天", listOf("早上", "晚上")))
        assertNull(policy.contextWord("去", choices) { _, _ -> 0.045 })
    }

    @Test fun preserveFullReadingsAndRespectHiddenCandidates() {
        val hits = CommonReadings.Matches(emptyList(), listOf("我们", "小米"), emptyList(), listOf("我们"))
        assertEquals("小米", policy.choose("96", "西门", hits, null, "小米", false))
        assertEquals("我们", policy.choose("96", "西门", hits.excluding(setOf("小米")), null, "小米", false))
        assertNull(policy.choose("96", "我", hits, null, "小米", true))
        assertNull(policy.choose("96", "西门", hits.copy(exact = listOf("我哦")), null, "小米", false))
    }

    @Test fun verifiedInitialsOutrankUnsupportedChainsOnlyWhenNoStrongerEvidenceExists() {
        val hits = CommonReadings.Matches(emptyList(), listOf("星月夜", "我想知道", "微信支付"), emptyList())
        fun winner(head: String, learned: String? = null, whole: Boolean = false) =
            policy.choose("9993", head, hits, null, learned, whole)
        assertEquals("我想知道", winner("有勇知方"))
        assertNull(winner("微信支付"))
        assertNull(winner("星月夜"))
        assertNull(winner("有勇知方", whole = true))
        assertEquals("微信支付", winner("有勇知方", learned = "微信支付"))
        assertNull(policy.choose("22", "长春", hits.copy(abbreviated = listOf("曹操")), null, null, false))
    }
}
