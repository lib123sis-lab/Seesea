// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KaomojiSuggestionsTest {
    @Test
    fun matchesFullPinyinAndChecksNineKeyWordsBeforeResolvingCollisions() {
        assertEquals("(^_^)", KaomojiSuggestions.match("kai'xin", null, emptyArray()))
        assertNull(KaomojiSuggestions.match("kai", null, emptyArray()))
        val digits = NineKeyCandidateRules.encodeDigits("kaixin")
        assertEquals("(^_^)", KaomojiSuggestions.match("", digits, arrayOf("開心", "开新")))
        assertNull(KaomojiSuggestions.match("", digits, arrayOf("开新", "可信")))
    }

    @Test
    fun keepsTwoTextCandidatesAndTheirOriginalIndices() {
        val (words, indices) = KaomojiSuggestions.place(
            arrayOf("开心", "开新", "(^_^)", "开心果"),
            intArrayOf(9, 2, 30, 4),
            "(^_^)",
        )
        assertEquals(listOf("开心", "开新", "(^_^)", "开心果"), words.toList())
        assertEquals(listOf(9, 2, KaomojiSuggestions.INDEX, 4), indices.toList())

        val (tooFew, _) = KaomojiSuggestions.place(arrayOf("开心", "😊"), intArrayOf(9, -1), "(^_^)")
        assertEquals(listOf("开心", "😊"), tooFew.toList())
    }
}
