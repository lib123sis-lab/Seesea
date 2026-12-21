// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class ReadingBoundaryTest {
    @Test fun shortPairAloneDoesNotCompleteAPreposition() {
        val chars = mapOf("ban" to listOf("班"), "ba" to listOf("把", "吧"))
        fun weak(word: String, known: String = "") = ReadingBoundary("我明天去上班",
            "wo ming tian qu shang ban".split(' '), chars::get, emptySet()) {
            it in setOf("上把", "上吧", known)
        }.shortenedEnding(word, "womingtianqushangba")
        assertTrue(weak("我明天去上把"))
        assertFalse(weak("我明天去上把", "去上把"))
        assertFalse(weak("我明天去上把", "我明天去上把"))
        assertFalse(weak("我明天去上吧"))
    }

    @Test fun nasalCompletionDefersOnlyUnverifiedLiteralEndings() {
        val chars = mapOf("qian" to listOf("欠", "钱"), "qia" to listOf("恰", "卡"),
            "qi" to listOf("岐"), "a" to listOf("啊"))
        val fence = ReadingBoundary("常觉亏欠", listOf("chang", "jue", "kui", "qian"),
            chars::get, setOf("常觉亏恰")) { it == "奎卡" }
        val code = "changjuekuiqia"
        assertTrue(fence.shortenedEnding("猖獗魁岐啊", code))
        assertTrue(fence.shortenedEnding("猖獗亏恰", code))
        for (word in listOf("常觉亏钱", "常觉亏恰", "长角奎卡", "常", "猖獗", "猖獗魁安啊"))
            assertFalse(word, fence.shortenedEnding(word, code))
        assertFalse(fence.shortenedEnding("猖獗亏恰", code + "n"))
        assertFalse(fence.shortenedEnding("猖獗亏恰", "cjkqia"))
    }

    @Test fun preserveNativePrefixesAndIndexedHomophones() {
        val boundary = ReadingBoundary(null, emptyList(), { null }, setOf("申请换考"),
            "猖獗", "申请缓考") { it in setOf("缓考", "换卡") }
        for (word in listOf("猖獗窥", "猖獗亏", "申请换靠")) assertTrue(word, boundary.conflicts(word))
        for (word in listOf("猖獗", "申请", "申请缓考", "申请换考", "申请换卡", "申请书"))
            assertFalse(word, boundary.conflicts(word))
    }

    @Test fun adjectiveSpliceRequiresTwoMatchingAlternatives() {
        val pair = listOf("常觉亏欠", "常觉愧疚")
        fun weak(word: String, choices: List<String> = pair, indexed: Boolean = false) =
            ReadingBoundary.weakLead(word, choices, { it == "猖獗" }, { indexed })
        assertTrue(weak("猖獗亏"))
        assertFalse(weak("猖獗亏", indexed = true))
        assertFalse(weak("猖獗亏", pair.take(1)))
        assertFalse(weak("常觉亏"))
        assertFalse(weak("猖獗"))
    }

    @Test fun shiftedSyllablesRespectProtectedChoices() {
        val chars = mapOf("nai" to listOf("乃", "奈", "奶"), "zhi" to listOf("至", "之", "汁"))
        val boundary = ReadingBoundary("将奈之何", listOf("jiang", "nai", "zhi", "he"),
            chars::get, setOf("激昂乃至"))
        assertTrue(boundary.conflicts("激昂奶汁"))
        assertFalse(boundary.conflicts("激昂乃至"))
        assertFalse(boundary.conflicts("将奈之何"))
        assertFalse(boundary.conflicts("姜奶"))
    }

    @Test fun initialConflictsPreservePolyphonesUnknownsAndUnalignedSegments() {
        val db = org.fcitx.fcitx5.android.input.candidates.SyllableCharIndex(mapOf(
            "nai" to listOf("奶", "奈", "耐"), "lai" to listOf("来", "耐"),
            "li" to listOf("理"), "lie" to listOf("列")))
        fun weak(word: String) = ReadingBoundary.initialConflict("mlnb", "茉莉奶白", word,
            conflicts = db::conflictingInitial)
        assertTrue(weak("命令列表"))
        assertFalse(weak("命令耐表"))
        assertFalse(weak("命令某表"))
        assertFalse(weak("命令"))
        assertTrue(db.conflictingInitial('l', '理', '奶'))
        assertFalse(db.conflictingInitial('n', '某', '理'))
        val phrase = "jiang nai zhi he"
        assertTrue(ReadingBoundary.initialConflict("jnzhihe", "将奈之何", "监理制和", phrase, db::conflictingInitial))
        assertFalse(ReadingBoundary.initialConflict("jiangnzhihe", "将奈之何", "监理制和", phrase, db::conflictingInitial))
    }

    @Test fun mixedEdgesNeedFullSyllablesAndKnownCharacters() {
        val table = mapOf("jiang" to listOf("将", "江"), "qian" to listOf("欠"), "ban" to listOf("班"))
        fun mismatch(code: String, lead: String) = ReadingBoundary.mismatchedMixedEdge(
            code, lead, "将奈之何", "jiang nai zhi he", table::get)
        assertTrue(mismatch("jiangnzhihe", "监理制和"))
        assertFalse(mismatch("jnzhihe", "监理制和"))
        assertFalse(mismatch("jiangnzhihe", "江南之鹤"))
        assertFalse(mismatch("jiangnzhihe", "监理"))
        assertTrue(ReadingBoundary.mismatchedMixedEdge("changjuekqian", "猖獗口腔", "常觉亏欠",
            "chang jue kui qian", table::get))
        assertFalse(ReadingBoundary.mismatchedMixedEdge("wmtqshangban", "我们提前上班", "我明天去上班",
            "wo ming tian qu shang ban", table::get))
    }

    @Test fun knownEndingMustFitTheTypedPenultimateSyllable() {
        fun weak(previous: String?, available: List<String>?) = ReadingBoundary.weakMixedLead(
            "雾霾天庆三八", "我明天去上班", { it == "三八" }, { false }, previous) { available }
        assertTrue(weak("shang", listOf("上", "商")))
        assertFalse(weak("shang", listOf("上", "三")))
        assertFalse(weak("shang", null))
        assertFalse(weak("shang", emptyList()))
        assertFalse(weak(null, listOf("上")))
    }

    @Test fun mixedTailOnlyDefersUnsupportedSplices() {
        fun weak(word: String, suggestion: String, attested: String = "", linked: Boolean = false) =
            ReadingBoundary.weakMixedLead(word, suggestion, { it == attested }, { linked })
        assertTrue(weak("我们太青山把", "我明天去上班"))
        assertTrue(weak("参加魁岐", "常觉亏欠"))
        assertFalse(weak("我报名吧", "我不明白"))
        assertFalse(weak("我明天去上班", "我明天去上班"))
        assertFalse(weak("参加", "常觉亏欠"))
        assertFalse(weak("我们太青山把", "我明天去上班", "山把"))
        assertFalse(weak("我们太青山把", "我明天去上班", "我们太青山把"))
        assertFalse(weak("我们太青山把", "我明天去上班", linked = true))
        assertFalse(weak("明天一起上班", "我明天去上班", "上班"))
    }

    @Test fun unfinishedMixedSpellingCanRepeatTheTailVowel() {
        val probe = ReadingBoundary("津津有味", emptyList(), { null }, emptySet())
        assertTrue(probe.redundantTail("津津有味而"))
        assertFalse(probe.redundantTail("津津有味道"))
        assertFalse(probe.redundantTail("津津有味"))
        assertFalse(probe.redundantTail("很有意思的"))
    }

    @Test fun fuzzyPairsTailsAndPolyphones() {
        val chars = mapOf("nai" to listOf("乃","奈","奶","耐"), "lai" to listOf("来","赖","耐"))
        val fence = ReadingBoundary("津津有味", listOf("jiang","nai","zhi","he"), chars::get, setOf("讲来"))
        for (w in listOf("津津有味而", "津津有味二", "将来只和", "将来之和", "将来")) assertTrue(w, fence.conflicts(w))
        for (w in listOf("将奈之何", "津津有味", "将耐", "姜奶", "讲来", "津津有味道", "将"))
            assertFalse(w, fence.conflicts(w))
        assertFalse(ReadingBoundary(null, emptyList(), { null }, emptySet()).conflicts("将来"))
    }
}
