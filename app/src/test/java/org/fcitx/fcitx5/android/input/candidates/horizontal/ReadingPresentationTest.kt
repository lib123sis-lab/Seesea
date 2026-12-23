// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingPresentationTest {
    @Test fun unambiguousInitialsBeatAnIsolatedCharacterButKeepPinnedChoices() {
        for ((code, phrase) in listOf("wbmb" to "我不明白", "jjyw" to "津津有味")) {
            val hits = CommonReadings.Matches(emptyList(), listOf(phrase), emptyList())
            fun rank(pin: Boolean) = ReadingPresentation.merge(hits, listOf("甲"), mapOf("甲" to 0),
                intArrayOf(11), -100, pin, false, code)
            val (words, tickets) = rank(false)
            assertEquals(listOf(phrase, "甲"), words.toList())
            assertEquals(listOf(-100, 11), tickets.toList())
            assertEquals("甲", rank(true).first.first())
        }
    }

    @Test fun singleSyllableDropsCompletionsButKeepsExactTicketsAndPins() {
        for ((code, single, noise) in listOf(Triple("ge", "个", "个人"), Triple("du", "读", "对啊"),
            Triple("dui", "对", "对啊"), Triple("sha", "啥", "是啊"), Triple("shua", "刷", "叔"), Triple("chan", "产", "长沙"), Triple("chan", "馋", "淳安"))) {
            val (words, ids) = ReadingPresentation.literalSyllable(code, arrayOf(noise, single, "自定"),
                intArrayOf(5, 11, -3), emptyList(), listOf(single), true, { _, id -> id == -3 }, { null })
            org.junit.Assert.assertArrayEquals(arrayOf(single, "自定"), words)
            org.junit.Assert.assertArrayEquals(intArrayOf(11, -3), ids)
        }
    }
    @Test fun completeSyllableKeepsRealCharactersWithTheirTickets() {
        val words = arrayOf("杭州东站", "干", "感", "敢", "干事")
        val tickets = intArrayOf(-333, 11, 12, 13, 14)
        fun apply(pin: Boolean) = ReadingPresentation.deferOverlongGuess("gan", words, tickets,
            { pin }, { listOf("干", "感", "敢") })
        apply(true)
        assertEquals("杭州东站", words.first())
        apply(false)
        assertEquals(listOf("干", "感", "敢", "杭州东站", "干事"), words.toList())
        assertEquals(listOf(11, 12, 13, -333, 14), tickets.toList())
    }

    @Test fun expandedChoicesKeepOrderAndSkipDuplicatesAndHiddenWords() {
        val result = ReadingPresentation.supplement(listOf("在", "再", "载"), listOf("再", "灾") +
            (1..50).map { it.toString() }, arrayOf("在")) { it == "载" }
        org.junit.Assert.assertEquals(listOf("再", "灾", "1"), result.take(3))
        org.junit.Assert.assertEquals(32, result.size)
    }

    @Test fun fullIndexIdiomPreservesBothPrefixTickets() {
        val code = "yifanfengshun"
        val full = listOf("一帆风顺")
        val words = arrayOf("一帆风顺", "一翻丰顺", "一番丰顺", "一帆", "一")
        val tickets = intArrayOf(0, 1, 2, 3, 4)
        ReadingPresentation.preferMatchingPrefixes(code, words, tickets, { null }, { false },
            verified = ReadingPresentation.withFullReading(emptyList(), full, code))
        assertEquals(listOf(0, 3, 4, 1, 2), tickets.toList())
        assertEquals(emptyList<String>(), ReadingPresentation.withFullReading(emptyList(), full + "一番风顺", code))
    }

    @Test fun uniqueFourSyllableNameReservesSelectableStemWithoutLosingTails() {
        fun order(exact: List<String>, pin: String = ""): List<Int> {
            val words = arrayOf("多梅尼卡", "多美你卡", "多枚你卡", "多美", "多")
            val ids = intArrayOf(-8, -105200, -105102, 2, 3)
            val readings = mapOf("多梅尼卡" to "duomeinika", "多美" to "duomei", "多梅" to "duomei")
            ReadingPresentation.preferMatchingPrefixes("duomeinika", words, ids,
                readings::get, { it == pin }, assemblies = -105107..-105100, verified = exact)
            return ids.toList()
        }
        val unchanged = listOf(-8, -105200, -105102, 2, 3)
        assertEquals(listOf(-8, 3, 2, -105200, -105102), order(listOf("多梅尼卡")))
        assertEquals(unchanged, order(listOf("多梅尼卡", "多美你卡")))
        assertEquals(unchanged, order(listOf("多梅尼卡"), "多枚你卡"))
    }

    @Test fun exactBackupKeepsNativeAndLearnedTickets() {
        val words = arrayOf("统治精英", "通知", "统治", "通知静音")
        val ids = intArrayOf(0, 1, 2, -115020)
        val backup = ReadingPresentation.fourCharacterBackup(words.first(), listOf("通知静音"))!!
        ReadingPresentation.reserveBackup(backup, words, ids) { it == "通知" }
        assertEquals(1, ids[1])
        ReadingPresentation.reserveBackup(backup, words, ids) { false }
        assertEquals(listOf("统治精英", "通知静音", "通知", "统治"), words.toList())
        assertEquals(listOf(0, -115020, 1, 2), ids.toList())
        assertEquals(null, ReadingPresentation.fourCharacterBackup("在说一遍", listOf("在说一遍", "再说一遍")))
        assertEquals(null, ReadingPresentation.fourCharacterBackup("通知", listOf("通知静音")))
    }

    @Test fun sharedFullReadingAndVerifiedInitialsKeepPersonalOverrides() {
        val index = CommonReadings.build(sequenceOf("中国科学院\tzhong guo ke xue yuan", "可以\tke yi",
            "可真好\tke zhen hao"), listOf("中国科学院"), mapOf("可以" to 258, "可真好" to 1))
        val original = listOf("可真好", "可以")
        val hits = index.lookup("5394", false)
        assertEquals(original.reversed(), index.restoreEvidence(original, hits))
        assertEquals(original, index.restoreEvidence(original, hits.excluding(setOf("可以"))))
        fun rank(pin: Boolean) = ReadingPresentation.merge(index.lookup("zgkxy", false),
            listOf("中国"), mapOf("中国" to 0), intArrayOf(8), -500, pin, false, "zgkxy")
        assertEquals("中国科学院", rank(false).first.first())
        assertEquals(8, rank(true).second.first())
        assertEquals(listOf("wouldn't've"), EnglishContractions.offers("wouldntve"))
    }

    @Test fun thirdSlotPrefersAnotherReadingOfTheFirstSyllableToFuzzyInitial() {
        val words = arrayOf("你喜欢", "你", "里", "离", "尼")
        val ids = intArrayOf(0, 2, 4, 6, 8)
        val readings = mapOf("你喜欢" to "nixihuan", "你" to "ni", "里" to "li", "离" to "li", "尼" to "ni")
        ReadingPresentation.preferMatchingPrefixes("nixihuan", words, ids, readings::get, { false })
        assertEquals(listOf("你喜欢", "你", "尼", "里", "离"), words.toList())
        assertEquals(listOf(0, 2, 8, 4, 6), ids.toList())
    }

    @Test fun firstPageWithoutLiteralStemOffersSameSyllablesWithRealIndices() {
        val words = arrayOf("你知道", "离职", "例子", "泥质", "你只", "你之")
        val ids = intArrayOf(0, 4, 1, 13, 5, 12)
        val readings = mapOf("你知道" to "nizhidao", "你知" to "nizhi", "你只" to "nizhi",
            "你之" to "nizhi", "泥质" to "nizhi", "离职" to "lizhi", "例子" to "lizi")
        ReadingPresentation.preferMatchingPrefixes("nizhidao", words, ids, readings::get, { false })
        assertEquals(listOf("你知道", "你只", "你之", "离职", "例子", "泥质"), words.toList())
        assertEquals(listOf(0, 5, 12, 4, 1, 13), ids.toList())
    }

    @Test fun stemFromLowerExpandedRowsKeepsItsOriginalTicket() {
        val words = "你知道 离职 例子 理智 励志 你只 吏治 溺职 立志 离子 荔枝 粒子 你之 泥质 腻子 栗子 拟制 李治 礼制 你".split(" ").toTypedArray()
        val ids = IntArray(words.size) { it }
        ReadingPresentation.preferMatchingPrefixes("nizhidao", words, ids,
            { if (it == "离职") "lizhi" else "nizhidao" }, { false })
        assertEquals("你", words[1])
        assertEquals(19, ids[1])
        assertEquals("离职", words[2])
    }

    @Test fun shorterBackupsYieldOnlyWhenReadingIsIncompatible() {
        fun render(spelling: String, pin: Boolean = false): List<Int> {
            val words = arrayOf("你知道", "离职", "例子", "你")
            val ids = intArrayOf(0, 1, 2, 3)
            ReadingPresentation.preferMatchingPrefixes("nizhidao", words, ids,
                { if (it == "离职") spelling else "nizhidao" }, { pin && it == "例子" })
            return ids.toList()
        }
        assertEquals(listOf(0, 3, 1, 2), render("lizhi"))
        assertEquals(listOf(0, 1, 2, 3), render("nizhi"))
        assertEquals(listOf(0, 1, 2, 3), render("lizhi", true))
    }

    @Test fun literalStemCanReplaceFuzzyButNotExactOrUnknownBackup() {
        fun render(backup: String?): List<String> {
            val words = arrayOf("喜欢你", "西环里", "喜欢")
            val ids = intArrayOf(1, 7, 8)
            ReadingPresentation.preferMatchingPrefixes("xihuanni", words, ids,
                { if (it == "西环里") backup else "xihuanni" }, { false })
            assertEquals(if (words[1] == "喜欢") 8 else 7, ids[1])
            return words.toList()
        }
        assertEquals("喜欢", render("xihuanli")[1])
        assertEquals("西环里", render("xihuanni")[1])
        assertEquals("西环里", render(null)[1])
    }

    @Test fun prefixMovesCannotDisplacePinnedIntermediateChoices() {
        val words = arrayOf("我喜欢", "我系湖安", "我系", "我喜")
        val ids = intArrayOf(0, 3, 4, 6)
        ReadingPresentation.preferMatchingPrefixes("woxihuan", words, ids, { "woxihuan" }, { it == "我系" })
        assertEquals(listOf(0, 3, 4, 6), ids.toList())
        assertEquals("我系", words[2])
    }

    @Test fun onlyOversegmentedShortAssembliesAreDeferred() {
        assertEquals(true, ReadingPresentation.deferAssembly(3, 4))
        assertEquals(true, ReadingPresentation.deferAssembly(4, 5))
        assertEquals(false, ReadingPresentation.deferAssembly(3, 3))
        assertEquals(false, ReadingPresentation.deferAssembly(0, 4))
        assertEquals(true, ReadingPresentation.deferAssembly(5, 5))
    }

    @Test fun generatedGuessesCanYieldToNativePrefixesWithoutChangingTheirTickets() {
        val words = arrayOf("我喜欢", "我系湖安", "我系湖岸", "我", "我喜")
        val ids = intArrayOf(0, -105100, -105101, 2, 3)
        ReadingPresentation.preferMatchingPrefixes("woxihuan", words, ids, { "woxihuan" }, { false }, -105107..-105100)
        assertEquals(listOf("我喜欢", "我喜", "我", "我系湖安", "我系湖岸"), words.toList())
        assertEquals(listOf(0, 3, 2, -105100, -105101), ids.toList())
    }

    @Test fun shorterNativeChoicesBeatOversegmentedBackups() {
        val words = arrayOf("我喜欢", "我系湖安", "我系湖岸", "我系", "我", "我喜")
        val tickets = intArrayOf(0, 1, 2, 3, 4, 5)
        ReadingPresentation.preferMatchingPrefixes("woxihuan", words, tickets, { "woxihuan" }, { false })
        assertEquals(listOf("我喜欢", "我喜", "我", "我系湖安", "我系湖岸", "我系"), words.toList())
        assertEquals(listOf(0, 5, 4, 1, 2, 3), tickets.toList())
    }

    @Test fun fallbackUsesOnlyNativeChoicesWithSameSyllableBoundary() {
        val words = arrayOf("你喜欢", "逆袭湖安", "利息", "逆袭")
        val tickets = intArrayOf(0, 1, 2, 3)
        val readings = mapOf("你喜欢" to "nixihuan", "你喜" to "nixi", "利息" to "lixi", "逆袭" to "nixi")
        ReadingPresentation.preferMatchingPrefixes("nixihuan", words, tickets, readings::get, { false })
        assertEquals(listOf("你喜欢", "逆袭", "逆袭湖安", "利息"), words.toList())
        assertEquals(listOf(0, 3, 1, 2), tickets.toList())
    }

    @Test fun preservesOtherReadingsAndPersonalAndAuxiliaryTickets() {
        val words = arrayOf("喜欢你", "西湖安妮", "喜欢")
        val tickets = intArrayOf(0, 1, 2)
        ReadingPresentation.preferMatchingPrefixes("xihuanni", words, tickets, { "xihuanni" }, { true })
        ReadingPresentation.preferMatchingPrefixes("xihuan", words, tickets, { "xihuanni" }, { false })
        ReadingPresentation.preferMatchingPrefixes("xihuanni", words, intArrayOf(0, 1, -2), { "xihuanni" }, { false })
        assertEquals(listOf("喜欢你", "西湖安妮", "喜欢"), words.toList())
        assertEquals(listOf(0, 1, 2), tickets.toList())
    }

    @Test fun ambiguousMissingVowelKeepsTheAttestedStemAndItsOwnTicket() {
        val input = listOf("泰山你", "泰山了", "泰山")
        fun display(enabled: Boolean, pin: Boolean = false) = ReadingPresentation.merge(
            CommonReadings.Matches(emptyList(), emptyList(), listOf("泰山", "泰顺")),
            input, input.withIndex().associate { it.value to it.index }, intArrayOf(0, 1, 2),
            -900, pin, false, "taishn", allowCorrection = enabled
        )
        assertEquals("泰山", display(true).first.first())
        assertEquals(-900, display(true).second.first())
        assertEquals("泰山你", display(false).first.first())
        assertEquals("泰山你", display(true, true).first.first())
    }

    private fun head(first: String, personal: Boolean = false, code: String = "dtz") =
        ReadingPresentation.merge(CommonReadings.Matches(emptyList(), listOf("地铁站"), emptyList()),
            listOf(first), mapOf(first to 0), intArrayOf(27), -900, personal, false, code)
    @Test fun completeInitialismBeatsParticleFragment() {
        val (words, indexes) = head("的台州")
        assertEquals("地铁站", words.first())
        assertEquals(-900, indexes.first())
        assertEquals(27, indexes[words.indexOf("的台州")])
    }
    @Test fun keepsPhrasesPinsAndSyllables() {
        assertEquals("打头阵", head("打头阵").first.first())
        assertEquals("的台州", head("的台州", true).first.first())
        assertEquals("的台州", head("的台州", code = "ditz").first.first())
    }
}
