// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import java.io.File
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import org.junit.Assert.*
import org.junit.Test

class PlaceQuestionTest {
    private val source = File("src/main/assets/lexicon/readings.tsv").useLines { SeeseaLexicon.parse(it) }

    private fun frame(code: String, hidden: String = "", exact: List<String> = emptyList()) =
        StripCorrections(code, exact, emptySet(), emptyMap(), null,
            StripFrameLookups({ emptyList() }, { emptyList() }), null, { it == hidden })

    @Test fun aCompleteLocationGetsItsOwnTicketBetweenTheLiteralAndTheRepair() {
        val cases = mapOf("nizaihangouma" to "你在邗沟吗", "niquguodaminghuma" to "你去过大明湖吗",
            "ninzaizhujiangma" to "您在珠江吗", "nimenzaihuangpujiangma" to "你们在黄浦江吗")
        for ((code, answer) in cases) {
            val corrections = frame(code)
            val page = StripEntries(arrayOf("原文", "你在杭州吗"), intArrayOf(7, ADAPTIVE_INDEX_BASE))
            assertTrue(code, corrections.offerPlace(page, { true }, source.places::get))
            assertArrayEquals(arrayOf("原文", answer, "你在杭州吗"), page.words)
            assertArrayEquals(intArrayOf(7, QUESTION_INDEX_BASE, ADAPTIVE_INDEX_BASE), page.ids)
            assertFalse(corrections.defer!!.invoke(answer))
            assertFalse(corrections.offerPlace(page, null, source.places::get))
        }
        assertTrue(source.rows.none { it.contains("zhwiki-place") })
    }

    @Test fun aRealHomophoneAndTheEngineRepairKeepTheirOriginalCommitActions() {
        val code = "nizaihangouma"
        val search = org.fcitx.fcitx5.android.input.candidates.CorrectionSearch(source.rows.asSequence())
        val corrections = frame(code)
        val page = StripEntries(arrayOf("你在汉沟吗", "你在"), intArrayOf(8, 9))
        corrections.apply(page, search.find(code, { _, _ -> 0 }), true, emptyList(), null)
        assertTrue(corrections.reserve(page, null))
        assertTrue(corrections.offerPlace(page, null, source.places::get))
        corrections.preferComplete(page, emptyList(), null)
        assertArrayEquals(arrayOf("你在汉沟吗", "你在邗沟吗", "你在杭州吗", "你在"), page.words)
        assertArrayEquals(intArrayOf(8, QUESTION_INDEX_BASE, ADAPTIVE_INDEX_BASE, 9), page.ids)
    }

    @Test fun twoVisibleQuestionsKeepAValidNativeReadingAndTheUniqueRepairWithTheirOwnTickets() {
        val code = "nizaihangouma"
        val hits = org.fcitx.fcitx5.android.input.candidates.CorrectionSearch(source.rows.asSequence())
            .find(code, { _, _ -> 0 })
        fun rank(visible: Int, native: String = "你在汉沟吗"): StripEntries {
            val corrections = frame(code)
            val page = StripEntries(arrayOf(native, "你在"), intArrayOf(8, 9))
            corrections.apply(page, hits, true, emptyList(), null)
            assertTrue(corrections.reserve(page, null))
            assertTrue(corrections.offerPlace(page, null, source.places::get))
            corrections.preferComplete(page, emptyList(), null)
            corrections.pairVisibleQuestions(page, visible)
            return page
        }
        val compact = rank(2)
        assertArrayEquals(arrayOf("你在汉沟吗", "你在杭州吗", "你在邗沟吗", "你在"), compact.words)
        assertArrayEquals(intArrayOf(8, ADAPTIVE_INDEX_BASE, QUESTION_INDEX_BASE, 9), compact.ids)
        assertEquals("你在邗沟吗", rank(3).words[1])
        assertEquals("你在邗沟吗", rank(2, "你在汉沟").words[1])
        assertEquals("你在邗沟吗", rank(2, "你不在这吗").words[1])
    }

    @Test fun completeLiteralPlaceCanLeadOnlyWhenTheEngineHeadIsUntrustedAndBroken() {
        val code = "nizaihangouma"
        val hits = org.fcitx.fcitx5.android.input.candidates.CorrectionSearch(source.rows.asSequence())
            .find(code, { _, _ -> 0 })
        fun rank(head: String, trusted: Boolean = false, offer: Boolean = true): StripEntries {
            val corrections = frame(code)
            val page = StripEntries(arrayOf(head, "你在"), intArrayOf(8, 9))
            corrections.apply(page, hits, true, emptyList(), head.takeIf { trusted })
            assertTrue(corrections.reserve(page, null))
            if (offer) assertTrue(corrections.offerPlace(page, null, source.places::get))
            corrections.preferComplete(page, emptyList(), head.takeIf { trusted })
            return page
        }
        val raw = "李再含狗马"
        val result = rank(raw)
        assertArrayEquals(arrayOf("你在邗沟吗", "你在杭州吗", raw, "你在"), result.words)
        assertArrayEquals(intArrayOf(QUESTION_INDEX_BASE, ADAPTIVE_INDEX_BASE, 8, 9), result.ids)
        assertEquals(raw, rank(raw, trusted = true).words.first())
        assertEquals(raw, rank(raw, offer = false).words.first())
        assertEquals("你在邗沟", rank("你在邗沟").words.first())
    }

    @Test fun lateSentenceAndChangingCorrectionAvailabilityKeepTheLiteralQuestionAndFreshTickets() {
        val code = "nizaihangouma"
        val hits = org.fcitx.fcitx5.android.input.candidates.CorrectionSearch(source.rows.asSequence())
            .find(code, { _, _ -> 0 })
        val stable = StableStrip()
        val literal = "你在邗沟吗"
        val raw = "李再含狗马"
        for ((revision, ticket) in listOf(4, GENERATED_SENTENCE_INDEX_BASE,
                NATIVE_ALTERNATIVE_INDEX_BASE, 12, 9).withIndex()) {
            val original = arrayOf(raw, "你在")
            val page = StripEntries(original.copyOf(), intArrayOf(ticket, 22))
            stable.apply(code, original, page.words, page.ids, visible = 2)
            val corrections = frame(code)
            val repair = revision != 3
            if (repair) corrections.apply(page, hits, true, emptyList(), null)
            assertEquals(repair, corrections.reserve(page, null))
            assertTrue(corrections.offerPlace(page, null, source.places::get))
            corrections.preferComplete(page, emptyList(), null)
            stable.displayed(code, page.words)
            assertEquals("revision $revision", literal, page.words[0])
            val nativeSlot = if (repair) 2 else 1
            assertEquals(raw, page.words[nativeSlot])
            assertEquals(ticket, page.ids[nativeSlot])
            assertEquals(QUESTION_INDEX_BASE, page.ids[0])
            if (repair) {
                assertEquals("你在杭州吗", page.words[1])
                assertEquals(ADAPTIVE_INDEX_BASE, page.ids[1])
            } else assertFalse("你在杭州吗" in page.words)
        }
    }

    @Test fun placeReadingDoesNotNeedATypoForAnotherCityToLead() {
        val cases = mapOf("niquguodaminghuma" to "你去过大明湖吗",
            "ninzaizhujiangma" to "您在珠江吗", "nimenzaihuangpujiangma" to "你们在黄浦江吗")
        for ((code, answer) in cases) {
            val corrections = frame(code)
            val raw = "泥" + answer.drop(1).dropLast(1) + "马"
            val page = StripEntries(arrayOf(raw, "你"), intArrayOf(18, 3))
            assertTrue(corrections.offerPlace(page, null, source.places::get))
            corrections.preferComplete(page, emptyList(), null)
            assertEquals(code, answer, page.words.first())
            assertArrayEquals(intArrayOf(QUESTION_INDEX_BASE, 18, 3), page.ids)
        }
    }

    @Test fun aLateNativeCopyRetainsItsTicketAndTheNextSpellingStartsOver() {
        val stable = StableStrip()
        val code = "nizaihangouma"
        val raw = "李再含狗马"
        val literal = "你在邗沟吗"
        val words = arrayOf(raw, "你在", literal, "李再含狗吗")
        val current = StripEntries(words.copyOf(), intArrayOf(1, 9, 17, 20))
        stable.apply(code, words, current.words, current.ids)
        val corrections = frame(code)
        assertFalse(corrections.offerPlace(current, null, source.places::get))
        corrections.preferComplete(current, emptyList(), null)
        stable.displayed(code, current.words)
        assertArrayEquals(arrayOf(literal, raw, "你在", "李再含狗吗"), current.words)
        assertArrayEquals(intArrayOf(17, 1, 9, 20), current.ids)
        val next = StripEntries(arrayOf("你在杭州吗", literal), intArrayOf(12, 34))
        for (changed in listOf("nizaihangoum", "nizaihangoumay", "nizaihangzhouma")) {
            stable.apply(changed, next.words.copyOf(), next.words, next.ids, visible = 2)
            val other = frame(changed)
            assertFalse(other.offerPlace(next, null, source.places::get))
            other.preferComplete(next, emptyList(), null)
            assertArrayEquals(intArrayOf(12, 34), next.ids)
        }
    }

    @Test fun attestedQuestionsRespectHomophonesTrustedHeadsAndProtectedSlots() {
        val exact = "你在杭州吗"
        val other = "李再航周马"
        fun rank(head: String = other, first: Int = 0, second: Int = 1,
                 trusted: String? = null, initials: List<String> = emptyList(), hidden: String = ""): String {
            val corrections = frame("nizaihangzhouma", hidden, listOf(exact))
            val page = StripEntries(arrayOf(head, "你在", exact), intArrayOf(first, second, 7))
            corrections.preferComplete(page, initials, trusted)
            return page.words.first()
        }
        assertEquals(exact, rank())
        for (literal in listOf("你在", "你在杭州", "你在杭洲吗", "你在杭洲嗎", "你在杭洲呢"))
            assertEquals(literal, rank(literal))
        assertEquals(other, rank(hidden = exact))
        assertEquals(other, rank(trusted = other))
        assertEquals(other, rank(initials = listOf(other)))
        for (ticket in listOf(LEARNED_INDEX_BASE, PERSONAL_INDEX_BASE)) {
            assertEquals(other, rank(first = ticket))
            assertEquals(other, rank(second = ticket))
        }
    }

    @Test fun aMissingCityOnsetStillNeedsAnUncontestedBrokenHead() {
        val code = "nizaingzhouma"
        val hits = org.fcitx.fcitx5.android.input.candidates.CorrectionSearch(source.rows.asSequence())
            .find(code, { _, _ -> 0 })
        fun rank(second: String): StripEntries {
            val corrections = frame(code)
            val page = StripEntries(arrayOf("逆转咒骂", second), intArrayOf(11, 14))
            corrections.apply(page, hits, true, emptyList(), null)
            assertTrue(corrections.reserve(page, null))
            assertFalse(corrections.offerPlace(page, null, source.places::get))
            corrections.preferComplete(page, emptyList(), null)
            return page
        }
        assertArrayEquals(intArrayOf(ADAPTIVE_INDEX_BASE, 11, 14), rank("你在").ids)
        assertArrayEquals(intArrayOf(11, ADAPTIVE_INDEX_BASE, 14), rank("你在北京吗").ids)
    }

    @Test fun noPartialCorrectionOrDisplacementOfARealSentence() {
        fun offered(code: String = "nizaihangouma", head: String = "你在", id: Int = 0,
                    hidden: String = "", exact: List<String> = emptyList()) =
            frame(code, hidden, exact).offerPlace(StripEntries(arrayOf(head), intArrayOf(id)), null, source.places::get)
        for (code in listOf("nizaihangzhouma","nizaishanghaima","nizaihangou","nizaihangoum",
                "nihangouma","nizaingzhouma","nizaishuijiaoma","nizaibeijingma"))
            assertFalse(code, offered(code))
        assertTrue(offered(head = "你在汉沟吗"))
        assertFalse(offered(head = "你在邗沟吗"))
        assertFalse(offered(id = LEARNED_INDEX_BASE))
        assertFalse(offered(id = PERSONAL_INDEX_BASE))
        assertFalse(offered(hidden = "邗沟"))
        assertFalse(offered(hidden = "你在邗沟吗"))
        assertFalse(offered(exact = listOf("已核实")))
    }
}
