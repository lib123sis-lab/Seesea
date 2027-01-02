// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.sentence.VerifiedSentencePrefix
import org.junit.Assert.*
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.junit.Test

class PendingWordPageTest {
    @Test fun delayedSpaceNeverReusesAPrefixTicketOrTreatsUnrankedPinyinAsLiteralText() {
        val words = listOf("何为", "何谓")
        val code = "hewei"
        repeat(1_000) { run ->
            val key = 3L * run
            val oldPage = PendingWordPage(code, words, key)
            val fresh = PendingWordPage(code, words, key + 2)
            // A partial native echo may arrive before or after backspace + retype.
            val native = code.take(run % (code.length + 1))
            val ahead = org.fcitx.fcitx5.android.input.preedit.PendingSpelling.behind(code, native)
            assertEquals(PinyinSpace.PENDING_WORD, PinyinSpace.target(fresh, key + 2, code, ahead))
            assertEquals(PinyinSpace.ENGINE, PinyinSpace.target(oldPage, key + 2, code, ahead))
            assertEquals(PinyinSpace.ENGINE, PinyinSpace.target(fresh, key + 2, "hewe", true))
            assertEquals(if (native == code) PinyinSpace.STRIP else PinyinSpace.ENGINE,
                PinyinSpace.target(null, key, code, ahead))
        }
    }

    @Test fun omittedInteriorPairNeedsAUniqueStrongCompleteReading() {
        val code = "yiqishghuo"
        val hit = AdaptiveCorrection.Hit("一起生活", "yiqishenghuo", 90, 2,
            emptyList(), strong = true, abbreviated = false)
        assertEquals(hit.word, previewOmission(code, listOf(hit)))
        assertNull(previewOmission(code, listOf(hit, hit.copy(strong = false))))
        for (other in listOf(hit.copy(strong = false), hit.copy(abbreviated = true),
            hit.copy(edits = 1), hit.copy(contextBackup = true), hit.copy(missingCityOnset = true),
            hit.copy(substitutions = listOf(1)), hit.copy(target = "en$code"),
            hit.copy(target = "${code}en"), hit.copy(target = "yiqishenghuo1"),
            hit.copy(target = "yiqishinghai"), hit.copy(word = "一起"))) {
            assertNull(previewOmission(code, listOf(other)))
        }
    }

    @Test fun deleteAndRetypeCannotReuseAnOldPageWithTheSameSpelling() {
        val ticket = PendingWordPage("hewei", listOf("何为"), 40)
        assertTrue(ticket.current(40))
        assertFalse(ticket.current(42))
    }

    private val words = listOf("何为", "何谓")
    private val page = PendingWordPage("hewei", words)

    @Test fun spaceSelectsOnlyTheDisplayedHeadAndTapsKeepTheirOwnWord() {
        val ids = page.indices
        assertNotEquals(ids[0], ids[1])
        assertTrue(ids.all(::isPendingWordIndex))
        assertTrue(page.accepts(PENDING_WORD_INDEX, "何为", "hewei", words, words.toTypedArray(), ids))
        assertFalse(page.accepts(PENDING_WORD_INDEX, "何谓", "hewei", words, words.toTypedArray(), ids))
        assertTrue(page.accepts(ids[1], "何谓", "hewei", words, words.toTypedArray(), ids))
        assertFalse(page.accepts(ids[1], "何为", "hewei", words, words.toTypedArray(), ids))
    }

    @Test fun changedSpellingPolicyOrPublishedRowsCannotRedirectAnEarlierPress() {
        val ids = page.indices
        val tap = ids[1]
        assertFalse(page.accepts(tap, "何谓", "hewe", words, words.toTypedArray(), ids))
        assertFalse(page.accepts(tap, "何谓", "hewei", emptyList(), words.toTypedArray(), ids))
        assertFalse(page.accepts(tap, "何谓", "hewei", words.reversed(), words.toTypedArray(), ids))
        assertFalse(page.accepts(tap, "何谓", "hewei", words, words.reversed().toTypedArray(), ids))
        assertFalse(page.accepts(tap, "何谓", "hewei", words, words.toTypedArray(), intArrayOf(1, 2)))
        assertFalse(isPendingWordIndex(PENDING_WORD_INDEX - 1))
        assertFalse(isPendingWordIndex(PENDING_WORD_INDEX + 3))
    }

    @Test fun prefixCanOnlyResolveTheSameTappedWordInTheSameEditor() {
        val editor = Any()
        val owner = org.fcitx.fcitx5.android.utils.EditorIdentity(12, 44, editor)
        val hint = WaitingPrefix("nihaop", "你好", 7, owner)
        val words = arrayOf("你好篇", "你好")
        val ids = intArrayOf(0, 6)
        assertNull(hint.nativeIndex(7, 12, 44, editor, words, ids))
        hint.tapped = true
        assertEquals(6, hint.nativeIndex(7, 12, 44, editor, words, ids))
        assertNull(hint.nativeIndex(7, 12, 44, Any(), words, ids))
        assertNull(hint.nativeIndex(7, 13, 44, editor, words, ids))
        assertNull(hint.nativeIndex(7, 12, 45, editor, words, ids))
        assertNull(hint.nativeIndex(8, 12, 44, editor, words, ids))
        assertNull(hint.nativeIndex(7, 12, 44, editor, words, intArrayOf(0)))
        assertNull(hint.nativeIndex(7, 12, 44, editor, arrayOf("你好篇"), ids))
        assertNull(hint.nativeIndex(7, 12, 44, editor, words, intArrayOf(0, -1)))
    }

    @Test fun unverifiedTailKeepsTheNativeStemButNeverDemotesAConfirmedMixedWord() {
        for ((code, word) in listOf("nihaop" to "你好篇", "jintianb" to "今天不", "woqup" to "我去篇")) {
            val short = word.dropLast(1)
            val page = arrayOf(word, "你", short)
            fun position(ids: IntArray, known: Boolean = false) =
                WaitingPrefix.preferred(code, page, ids, { p, w -> p == code.dropLast(1) && w == short }, { known })
            val ids = intArrayOf(0, 3, 5)
            assertEquals(2, position(ids))
            assertEquals(2, WaitingPrefix.preferred(code, page, intArrayOf(0, 2, -100),
                { _, _ -> true }, { false }, arrayOf(word, short), intArrayOf(0, 7)))
            assertEquals(-1, position(ids, true))
            assertEquals(-1, position(intArrayOf(0, 3, -1)))
            assertEquals(-1, position(intArrayOf(-1, 3, 5)))
            assertEquals(-1, position(intArrayOf(0)))
            assertEquals(-1, WaitingPrefix.preferred(code + "a", page, ids, { _, _ -> true }, { false }))
        }
    }

    @Test fun onlyAnUnfinishedOnsetCanHaveATemporaryPrefix() {
        assertEquals("nihao", WaitingPrefix.stem("nihaop"))
        assertEquals("jintian", WaitingPrefix.stem("jintianx"))
        for (code in listOf("nihao", "nihaoa", "jintian", "xingxing", "nihao2", "ni'hao", ""))
            assertNull(code, WaitingPrefix.stem(code))
    }
    @Test fun rawLettersYieldToVerifiedChineseTicketsOnly() {
        for ((code, word) in listOf("nihaop" to "你好", "jintianb" to "今天", "woqup" to "我去")) {
            val words = arrayOf(code, "我", word)
            fun choice(ids: IntArray) = WaitingPrefix.preferred(code, words, ids,
                { stem, candidate -> stem == code.dropLast(1) && candidate == word }, { false })
            assertEquals(2, choice(intArrayOf(7, 0, 3)))
            assertEquals(-1, choice(intArrayOf(7, 0, -3)))
            val prefix = VerifiedSentencePrefix(word, code, code.takeLast(1))
            assertTrue(prefix.matchesComposition(code))
            assertFalse(prefix.matchesComposition(code + "a"))
            assertEquals(code.takeLast(1), prefix.planFor(code).remainder)
        }
    }
}
