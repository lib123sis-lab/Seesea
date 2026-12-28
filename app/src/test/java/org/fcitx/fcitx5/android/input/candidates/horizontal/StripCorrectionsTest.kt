// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates.PLACEHOLDER_INDEX
import org.junit.Assert.*
import org.junit.Test

class StripCorrectionsTest {
    private fun frame(
        code: String = "nihoa", pins: Set<String> = emptySet(), hidden: Set<String> = emptySet(),
        types: Map<Int, CandidateChipType> = emptyMap(), exact: List<String> = emptyList(),
        promoted: String? = null,
    ) = StripCorrections(code, exact, pins, types, null,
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
}
