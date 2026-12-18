/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class CandidateMenuPolicyTest {
    @Test fun wordsAndCharacters() {
        for (word in listOf("我", "你好", "hello", "北京大学", "！", "。", "“”", "😊", "😊😊", "👍🏽", "👩‍💻", "❤️", "(╯°□°)╯")) {
            assertTrue(CandidateMenuPolicy.reactsToLongPress(word))
            assertFalse(CandidateMenuPolicy.reactsToLongPress(word, passwordField = true))
            assertFalse(CandidateMenuPolicy.reactsToLongPress(word, specialEntry = true))
        }
        for (word in listOf("", "  ", "\t", "\u200D", "\uFE0F", "abc\n"))
            assertFalse(CandidateMenuPolicy.reactsToLongPress(word))
    }

    @Test fun preservesAndDeduplicatesNativeTickets() {
        val (words, ids) = CandidateMenuPolicy.promote(arrayOf("你", "你好", "拟", "你好"), intArrayOf(6, 9, 12, 16), "你好", -1)
        assertArrayEquals(arrayOf("你好", "你", "拟"), words)
        assertArrayEquals(intArrayOf(9, 6, 12), ids)
    }

    @Test fun dropdownOnlyGetsLiteralTicket() {
        for (id in intArrayOf(-1, -120000)) {
            val (words, ids) = CandidateMenuPolicy.promote(arrayOf("你"), intArrayOf(9), "你好", id)
            assertArrayEquals(arrayOf("你好", "你"), words)
            assertArrayEquals(intArrayOf(id, 9), ids)
        }
    }
}
