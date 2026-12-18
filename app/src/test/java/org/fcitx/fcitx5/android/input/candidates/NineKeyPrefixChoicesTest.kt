// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class NineKeyPrefixChoicesTest {
    @Test fun pureInitialChoicesPreserveExactLengthAndPronunciation() {
        val index = CommonReadings.build(sequenceOf("今天\tjin tian", "今天晚上\tjin tian wan shang",
            "今天晚上吃什么\tjin tian wan shang chi shen me"))
        val code = "5897276"
        val word = "今天晚上吃什么"
        val chips = NineKeyPrefixChoices.initialChips(code, word, index)
        val alternatives = NineKeyPrefixChoices.initialChips(code, word, index) {
            assertEquals("jin", it)
            listOf("今", "金", "进", "金", "今天")
        }.drop(chips.size)
        assertEquals(listOf("金", "进"), alternatives.map { it.word })
        assertTrue(alternatives.all { it.remainingDigits == "897276" })
        assertEquals(listOf("今天", "今天晚上", "今"), chips.map { it.word })
        assertEquals(listOf("97276", "276", "897276"), chips.map { it.remainingDigits })
        for (chip in chips) {
            val rest = NineKeyPrefixChoices.continuation(code, word, "jtwscsm", chip)
            assertEquals(word.drop(chip.word.length), rest?.word)
            assertNull(NineKeyPrefixChoices.continuation(code, word, "jtwscsz", chip))
        }
        assertTrue(NineKeyPrefixChoices.initialChips("5897277", word, index).isEmpty())
    }

    @Test fun mixedStationPrefixRequiresIndependentReadingAndPreservesTheRest() {
        val index = CommonReadings.build(sequenceOf("上海\tshang hai", "上海虹桥\tshang hai hong qiao"))
        val code = "74264447"
        val reading = index.previewSpelling("上海虹桥", code)
        assertEquals("shang", index.sideHints(code, emptySet())["上海虹桥"])
        val chip = requireNotNull(NineKeyPrefixChoices.mixedPair(code, "上海虹桥", reading, index))
        assertEquals("上海", chip.word)
        assertEquals("47", chip.remainingDigits)
        assertEquals("虹桥", NineKeyPrefixChoices.continuation(code, "上海虹桥", reading, chip)?.word)
        assertNull(NineKeyPrefixChoices.mixedPair(code, "上嗨虹桥", reading, index))
    }

    @Test fun mixedContinuationRequiresMatchingWordAndExactSplit() {
        val chip = org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates.Chip("杭", 0, "4264", "939")
        fun carry(word: String, reading: String) =
            NineKeyPrefixChoices.continuation("4264939", word, reading, chip)
        val head = NineKeyPrefixChoices.mixedHead("4264939", "杭州东站", "hang z d z")
        assertEquals("杭", head?.word)
        assertEquals("4264", head?.consumedDigits)
        assertNull(NineKeyPrefixChoices.mixedHead("4264939", "杭州东站", "hang z h z"))
        assertNull(NineKeyPrefixChoices.mixedHead("4939", "杭州东站", "h z d z"))
        val value = carry("杭州东站", "hang z d z")
        assertEquals("州东站", value?.word)
        assertEquals("z d z", value?.spelling)
        assertNull(carry("航州东站", "hang z d z"))
        assertNull(carry("杭州东站", "hang z h z"))
        assertNull(carry("杭州东站", "han gz d z"))
        assertNull(carry("杭州东站", "hang z d"))
        val session = org.fcitx.fcitx5.android.input.keyboard.NineKeySessionBuffer()
        session.mirror("939")
        session.continuation = value
        session.backspace()
        session.append('9')
        assertNull(session.continuation)
        session.continuation = value
        session.clear()
        assertNull(session.continuation)
    }

    @Test fun undecodedRunRetainsExactSuffixAndHonorsExclusions() {
        val table = NineKeySyllables.forTests(listOf(NineKeySyllables.Entry("she", "743", 90)))
        val chips = NineKeyPrefixChoices.undecoded("743999", table, setOf("舍"), setOf("社")) {
            listOf("舍", "设", "社", "蛇")
        }
        assertEquals(listOf("设", "蛇"), chips.map { it.word })
        assertTrue(chips.all { it.consumedDigits == "743" && it.remainingDigits == "999" })
        assertTrue(NineKeyPrefixChoices.undecoded("743", table, emptySet(), emptySet()) { listOf("设") }.isEmpty())
    }

    private fun choices(code: String, reading: String?) = NineKeyPrefixChoices.chips(
        code, reading, "今天见", setOf("斤"), setOf("近"),
        { listOf("今", "金", "斤", "近", "进", "今") },
        { if (it == "5468426") listOf("今天") else emptyList() }
    )

    @Test fun completeSentenceAndExactPrefixHaveDistinctCommitSpans() {
        val choices = choices("54684265426", "jin tian jian")
        assertEquals(listOf("今天", "今", "金", "进"), choices.map { it.word })
        assertEquals("5426", choices.first().remainingDigits)
        assertEquals("84265426", choices[1].remainingDigits)
        assertEquals("546", choices[1].consumedDigits)
        assertEquals(listOf("今天见", "今天", "今", "金", "进"),
            NineKeyPrefixChoices.merge(listOf("今天见"), choices))
    }

    @Test fun partialTapKeepsTheExactLastSyllable() {
        val chip = NineKeyPrefixChoices.chips("96348", "wo diu", "我丢", emptySet(), emptySet(),
            { listOf("握", "我") }, { emptyList() }).first()
        assertEquals("我", chip.word)
        assertEquals("diu", NineKeyPrefixChoices.suffix("96348", "wo diu", chip))
        assertNull(NineKeyPrefixChoices.suffix("96349", "wo diu", chip))
        assertNull(NineKeyPrefixChoices.suffix("96348", "wo e gu", chip))
    }

    @Test fun incompleteTailUsesOnlyAProvenHeadReading() {
        val table = NineKeySyllables.forTests(listOf(NineKeySyllables.Entry("she", "743", 90)))
        fun choices(code: String) = NineKeyPrefixChoices.partial(code, "社会学", table, setOf("舍"), emptySet()) {
            listOf("设", "社", "舍")
        }
        val chips = choices("743444983")
        assertEquals(listOf("社", "设"), chips.map { it.word })
        assertEquals("444983", chips.first().remainingDigits)
        assertTrue(choices("742444983").isEmpty())
    }

    @Test fun correctionsStayReachableButNeverDisplaceARealWinner() {
        val base = listOf("英国", "英国人", "英", "英国式", "英国媒体", "赢过", "应", "影", "营")
        val hits = CommonReadings.Matches(listOf("英国"), emptyList(), listOf("中国"))
        val words = NineKeyPrefixChoices.reserve(base, hits, false)
        assertEquals(base.take(4), words.take(4))
        assertTrue("中国" in words.take(8))
        assertEquals("英国", NineKeyPrefixChoices.reserve(base, hits.copy(exact = emptyList()), false).first())
    }

    @Test fun reattachmentKeepsTheSameAbbreviationButNeverRestoresHiddenWords() {
        val words = listOf("无畏契约", "王者荣耀")
        val hits = CommonReadings.Matches(emptyList(), words, emptyList())
        assertEquals(words.reversed(), NineKeyPrefixChoices.reserve(words, hits, false, "王者荣耀"))
        assertEquals(words, NineKeyPrefixChoices.reserve(words, hits, false))
        val filtered = hits.excluding(setOf("王者荣耀"))
        assertEquals(words.take(1), NineKeyPrefixChoices.reserve(words.take(1), filtered, false, "王者荣耀"))
        assertEquals(words, NineKeyPrefixChoices.reserve(words, hits.copy(exact = words.take(1)), false, "王者荣耀"))
    }

    @Test fun oneTrustedInitialismSharesACrowdedSyllable() {
        val chars = listOf("苦", "路", "库", "哭", "裤", "酷")
        val common = CommonReadings.Matches(emptyList(), listOf("今天"), emptyList(), listOf("今天"))
        val result = NineKeyPrefixChoices.reserve(chars + "今天", common, true, alternateCount = 16)
        assertEquals(listOf("苦", "路", "今天"), result.take(3))
        assertEquals(chars, result.filter { it.length == 1 })
    }

    @Test fun denseInitialsLeaveRoomForAlternateSyllables() {
        val chars = (1..22).map { "字$it" }
        val phrases = (1..12).map { "词$it" }
        val hits = CommonReadings.Matches(emptyList(), phrases, emptyList())
        val result = NineKeyPrefixChoices.reserve(chars, hits, true, alternateCount = 14)
        assertTrue(result.take(24).containsAll(chars))
        val sparse = NineKeyPrefixChoices.reserve(chars, hits, true, alternateCount = 8)
        assertTrue(sparse.take(16).containsAll(phrases.take(10)))
        assertTrue(sparse.take(25).containsAll(chars.take(15)))
        assertTrue(sparse.containsAll(phrases))
        assertEquals(chars.take(6), result.take(6))
        assertTrue(result.take(20).containsAll(chars.take(17)))
        assertTrue(result.containsAll(phrases))
    }

    @Test fun neverInferOffsetsForTypoAbbreviationOrOneSyllable() {
        assertTrue(choices("546", "jin").isEmpty())
        assertTrue(choices("5468", "jin t").isEmpty())
        assertTrue(choices("5468427", "jin tian").isEmpty())
        assertTrue(choices("5468426", null).isEmpty())
    }

    @Test fun trueInitialsKeepTheirSlotsBeforeWeakSpellingCorrections() {
        val hits = CommonReadings.Matches(emptyList(), listOf("苏轼", "普陀山", "钱塘区"), listOf("如期"))
        val words = listOf("普陀山", "苏轼", "如期", "苏", "钱塘区")
        val display = NineKeyPrefixChoices.reserve(words, hits, false, digitCount = 3)
        assertEquals(listOf("普陀山", "钱塘区", "苏轼"), display.take(3))
        assertEquals(words.toSet(), display.toSet())
        assertEquals(words.size, display.size)
    }
}
