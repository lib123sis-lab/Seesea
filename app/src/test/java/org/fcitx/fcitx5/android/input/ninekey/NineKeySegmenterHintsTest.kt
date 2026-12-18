/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeySegmenterHintsTest {

    private fun table() = NineKeySyllables.forTests(
        listOf(
            NineKeySyllables.Entry("he", "43", 120),
            NineKeySyllables.Entry("ge", "43", 100),
            NineKeySyllables.Entry("li", "54", 90),
            NineKeySyllables.Entry("jie", "543", 80),
            NineKeySyllables.Entry("de", "33", 70),
            NineKeySyllables.Entry("xi", "94", 60),
            NineKeySyllables.Entry("a", "2", 50),
            NineKeySyllables.Entry("hao", "426", 40),
        )
    )

    @Test
    fun candidateInitialsWinOverTheDpGuess() {
        // 回来就担心 hui'lai'jiu'dan'xin -> h l j d x -> 45539
        val hint = NineKeySegmenter.lettersHint(
            "45539",
            table(),
            candidates = listOf("回来就担心"),
            pinyinOf = { if (it == "回来就担心") "hui'lai'jiu'dan'xin" else null }
        )
        assertNotNull(hint)
        assertEquals("hljdx", hint!!.letters)
        assertTrue(hint.fromCandidate)
        assertEquals(5, hint.groups.size)
    }

    @Test
    fun fallbackUsesTheMostFrequentInitialAndIsMarkedAsGuess() {
        val hint = NineKeySegmenter.lettersHint("43", table())
        assertNotNull(hint)
        assertTrue(hint!!.letters.length == 2)
        assertTrue(!hint.fromCandidate)
        assertTrue(hint.letters[0] in 'a'..'z')
        assertTrue(hint.letters[1] in 'a'..'z')
    }

    @Test
    fun candidateWhoseInitialsDoNotEncodeTheRunIsRejected() {
        // aha encodes 242, not 43, so the fallback must be used instead of a wrong candidate.
        val hint = NineKeySegmenter.lettersHint(
            "43",
            table(),
            candidates = listOf("啊哈"),
            pinyinOf = { "a'ha" }
        )
        assertNotNull(hint)
        assertTrue(!hint!!.fromCandidate)
    }

    @Test
    fun emptyRunHasNoHint() {
        assertNull(NineKeySegmenter.lettersHint("", table()))
        assertNull(NineKeySegmenter.lettersHint("x", table()))
    }

    @Test
    fun emptyTableHasNoFallbackHint() {
        val empty = NineKeySyllables.forTests(emptyList())
        assertNull(NineKeySegmenter.lettersHint("43", empty))
    }
}
