// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates.PLACEHOLDER_INDEX
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.junit.Assert.*
import org.junit.Test

class StripCorrectionsTest {
    @Test fun protectLiteralInitialsBeforeSpendingAnySlotsOnCrossCodeAlternatives() {
        val native = arrayOf("住宅建设", "制造技术", "在职教师")
        val page = StripEntries(native.copyOf(), intArrayOf(3, 1, 2))
        val guesses = listOf(hit("自动驾驶", false).copy(target = "zdjs", abbreviated = true),
            hit("制霉菌素", false).copy(target = "zmjs", abbreviated = true))
        frame("zzjs").apply(page, guesses, true, listOf("住宅建设"), null)
        assertArrayEquals(native + "自动驾驶", page.words)
        assertArrayEquals(intArrayOf(3, 1, 2, ADAPTIVE_INDEX_BASE), page.ids)

        val reading = "zhu'zhai'jian'she"
        val full = NineKeyFull.parse(sequenceOf("${NineKeyCandidateRules.encodeDigits(reading)}=住宅建设|$reading"))
        full.warmPinyinIndex()
        val nativeOnly = StripEntries(native.copyOf(), intArrayOf(3, 1, 2))
        frame("zzjs", full = full).apply(nativeOnly, guesses, true, emptyList(), null)
        assertArrayEquals(page.words, nativeOnly.words)
        assertArrayEquals(page.ids, nativeOnly.ids)

        val partial = StripEntries(arrayOf("枝", "芝"), intArrayOf(5, 4))
        frame("zzjs").apply(partial, guesses.take(1), true, emptyList(), null)
        assertEquals("自动驾驶", partial.words[1])
    }

    @Test fun literalAbbreviationsMayHaveSyntheticIds() {
        val reading = "bu'ke'si'yi"
        val full = NineKeyFull.parse(sequenceOf("${NineKeyCandidateRules.encodeDigits(reading)}=不可思议|$reading"))
        full.warmPinyinIndex()
        val page = StripEntries(arrayOf("不", "不可思议", "比"), intArrayOf(3, -77, 4))
        val guess = hit("边际收益", false).copy(target = "bjsy", abbreviated = true)
        frame("bksy", types = mapOf(-77 to CandidateChipType.ABBREV), full = full)
            .apply(page, listOf(guess), true, emptyList(), null)
        assertEquals("不可思议", page.words[1])
        assertEquals(-77, page.ids[1])
    }

    private fun frame(
        code: String = "nihoa", pins: Set<String> = emptySet(), hidden: Set<String> = emptySet(),
        types: Map<Int, CandidateChipType> = emptyMap(), exact: List<String> = emptyList(),
        promoted: String? = null, full: NineKeyFull? = null,
    ) = StripCorrections(code, exact, pins, types, full,
        StripFrameLookups({ emptyList() }, { emptyList() }), promoted, hidden::contains)

    private fun hit(word: String = "你好", strong: Boolean = true, context: Boolean = false) =
        AdaptiveCorrection.Hit(word, "nihao", 90, 1, emptyList(), strong, false, context)

    @Test fun excludesHiddenAndPinnedRepairsBeforeChoosingASuggestion() {
        val page = StripEntries(arrayOf("你", "拟"), intArrayOf(8, 3))
        val corrections = frame(hidden = setOf("泥好"), pins = setOf("拟好"))
        corrections.apply(page, listOf(hit("泥好"), hit("拟好"), hit()), true, emptyList(), null)
        assertTrue(corrections.active)
        assertArrayEquals(arrayOf("你好", "你", "拟"), page.words)
        assertArrayEquals(intArrayOf(ADAPTIVE_INDEX_BASE, 8, 3), page.ids)
        assertFalse(corrections.reserve(page, null))
    }

    @Test fun personalAndContactHeadsSurviveStrongCorrections() {
        val protected = listOf(
            PERSONAL_INDEX_BASE to frame(),
            LEARNED_INDEX_BASE to frame(),
            12 to frame(types = mapOf(12 to CandidateChipType.CONTACT)),
            13 to frame(pins = setOf("你")),
            14 to frame(exact = listOf("你")),
        )
        for ((id, corrections) in protected) {
            val page = StripEntries(arrayOf("你", "拟", "泥", "尼"), intArrayOf(id, 7, 9, 11))
            corrections.apply(page, listOf(hit()), true, emptyList(), null)
            assertArrayEquals(arrayOf("你", "拟", "泥", "你好", "尼"), page.words)
            assertArrayEquals(intArrayOf(id, 7, 9, ADAPTIVE_INDEX_BASE, 11), page.ids)
        }
    }

    @Test fun matchingNativeRepairKeepsItsTicketAndEarlierDeferralExemptsProtectedChoices() {
        val page = StripEntries(arrayOf("你", "泥", "你好", "拟好"), intArrayOf(4, 6, 21, LEARNED_INDEX_BASE))
        val corrections = frame()
        corrections.defer = { true }
        corrections.apply(page, listOf(hit()), true, emptyList(), null)
        assertArrayEquals(arrayOf("你好", "你", "泥", "拟好"), page.words)
        assertArrayEquals(intArrayOf(21, 4, 6, LEARNED_INDEX_BASE), page.ids)
        val defer = requireNotNull(corrections.defer)
        assertTrue(defer("泥"))
        assertFalse(defer("你好"))
        assertFalse(defer("拟好"))
    }

    @Test fun contextBackupRequiresLiteralAndMayNotDisplaceAProtectedSecondSlot() {
        for (second in listOf(7, PERSONAL_INDEX_BASE, LEARNED_INDEX_BASE)) {
            val page = StripEntries(arrayOf("你", "你好"), intArrayOf(2, second))
            val corrections = frame()
            corrections.apply(page, listOf(hit(strong = false, context = true)), true, emptyList(), null)
            assertFalse(corrections.active)
            assertEquals(second == 7, corrections.reserve(page) { true })
            assertArrayEquals(arrayOf("你", "你好"), page.words)
            assertArrayEquals(intArrayOf(2, if (second == 7) ADAPTIVE_INDEX_BASE else second), page.ids)
            if (second == 7) assertFalse(requireNotNull(corrections.defer)("你好"))
        }
    }

    @Test fun placeholderCanOnlyBecomeAnAllowedNonContextualCorrection() {
        for ((hidden, context) in listOf(false to false, true to false, false to true)) {
            val page = StripEntries(arrayOf("…"), intArrayOf(PLACEHOLDER_INDEX))
            val corrections = frame(hidden = if (hidden) setOf("你好") else emptySet())
            corrections.apply(page, listOf(hit(context = context)), true, emptyList(), null)
            val allowed = !hidden && !context
            assertEquals(allowed, corrections.reserve(page, null))
            assertEquals(if (allowed) "你好" else "…", page.words.single())
            assertEquals(if (allowed) ADAPTIVE_INDEX_BASE else PLACEHOLDER_INDEX, page.ids.single())
        }
    }

    @Test fun promotedPhraseAndShortTrustedLiteralKeepOriginalOrder() {
        for (corrections in listOf(frame(promoted = "你"), frame(code = "ni"))) {
            val page = StripEntries(arrayOf("你", "拟"), intArrayOf(2, 6))
            corrections.apply(page, listOf(hit(strong = false)), true, emptyList(), "你")
            assertFalse(corrections.active)
            assertFalse(corrections.reserve(page, null))
            assertArrayEquals(intArrayOf(2, 6), page.ids)
        }
    }

    @Test fun completeSentencePrecedesAnUnverifiedAssemblyButNotARealNativeReading() {
        val code = "womingtianqushangban"
        val exact = "我明天去上班"
        val other = "沃明田曲上半"
        fun rank(ticket: Int = 14, reading: String? = null, verified: List<String> = listOf(exact),
                 pins: Set<String> = emptySet(), types: Map<Int, CandidateChipType> = emptyMap()): StripEntries {
            val page = StripEntries(arrayOf(other, exact, "我明天"), intArrayOf(ticket, 11, 3))
            frame(code, pins, types = types, exact = verified).preferComplete(page, emptyList(), null) { reading }
            return page
        }
        val generated = rank(GENERATED_SENTENCE_INDEX_BASE)
        assertArrayEquals(arrayOf(exact, other, "我明天"), generated.words)
        assertArrayEquals(intArrayOf(11, GENERATED_SENTENCE_INDEX_BASE, 3), generated.ids)
        assertEquals(exact, rank(reading = "womingtianqushangpan").words.first())
        for (reading in listOf(code, null, "womingtian"))
            assertEquals(other, rank(reading = reading).words.first())
        assertEquals(other, rank(GENERATED_SENTENCE_INDEX_BASE, verified = emptyList()).words.first())
        assertEquals(other, rank(GENERATED_SENTENCE_INDEX_BASE, verified = listOf(exact, "我明天去上半")).words.first())
        assertEquals(other, rank(GENERATED_SENTENCE_INDEX_BASE, pins = setOf(other)).words.first())
        assertEquals(other, rank(reading = "other", types = mapOf(14 to CandidateChipType.CONTACT)).words.first())
        assertEquals(other, rank(ADAPTIVE_INDEX_BASE).words.first())
    }
}
