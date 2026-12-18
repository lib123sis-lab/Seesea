// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.fcitx.fcitx5.android.data.dict.UserDictEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UserShortcutIndexTest {
    private val index = UserShortcutIndex(listOf(
        PinyinCustomPhrase("nihao", 2, "你好！"),
        PinyinCustomPhrase("nihao", 1, "你还好吗"),
        PinyinCustomPhrase("nihao", -1, "停用词"),
        PinyinCustomPhrase("x", 1, "单字母"),
        PinyinCustomPhrase("xs", 2, "🤣")
    ))

    @Test fun exactCodeSurvivesBothFinalPasses() {
        assertEquals("你还好吗", index.first("Ni Hao"))
        assertEquals("你还好吗", index.first("ni'hao"))
        assertNull(index.first("ni"))
        val promoted = ExactPhrasePromotion.promote(arrayOf("你好", "你还好吗"), intArrayOf(6, 4), index.first("nihao"))
        assertEquals(listOf(4, 6), promoted.second.toList())
        val base = listOf("你好", "你还好吗", "你", "好")
        val matches = index.matches("64426", emptySet(), null)
        assertEquals(listOf("你还好吗", "你好！", "你好", "你", "好"), UserShortcutIndex.insert(base, matches))
    }

    @Test fun skipsHiddenDisabledBuiltinAndMismatchedSelection() {
        assertEquals(listOf("你好！"), index.matches("64426", setOf("你还好吗"), null).map { it.value })
        assertEquals(emptyList<String>(), index.matches("64426", emptySet(), "mihao").map { it.value })
        assertEquals(emptyList<String>(), index.matches("97", emptySet(), null).map { it.value })
        assertEquals(listOf("单字母"), index.matches("9", emptySet(), "x").map { it.value })
        assertEquals(listOf("97" to "开"), NineKeyCandidateRules.phrasePairs(
            sequenceOf("xs,-1=停", "xs,0=停", "xs,1=开"), 2
        ).toList())
    }

    @Test fun fullAndNineKeyPlacementKeepOriginalCommitTickets() {
        val words = arrayOf("行", "航", "行")
        val rows = listOf(PinyinCustomPhrase("hang", 1, "航"))
        val (placed, full) = UserShortcutIndex.place(words, intArrayOf(3, 4, 5), rows, -120000)
        assertEquals(listOf("航", "行", "行"), placed.toList())
        assertEquals(listOf(-120000, 3, 5), full.toList())
        val nine = UserShortcutIndex.place(words, intArrayOf(-1, -2, -3), rows, null)
        assertEquals(listOf(-2, -1, -3), nine.second.toList())
        val empty = UserShortcutIndex.place(arrayOf("hang"), intArrayOf(Int.MIN_VALUE), rows, -120000)
        assertEquals(listOf("航"), empty.first.toList())
    }

    @Test fun manualRanksApplyToLettersAndDigitsWithoutMovingNaturalHits() {
        val custom = UserShortcutIndex(emptyList(), listOf(
            UserDictEntry("我丢", "wodiu", position = 1),
            UserDictEntry("我丢！", "wodiu", position = 3),
            UserDictEntry("我丢了", "wodiu"),
            UserDictEntry("其他", "wodiu", position = 99),
        ))
        val letters = custom.personal("wo'diu")
        val digits = custom.matches("96348", emptySet(), "wodiu")
        assertEquals(letters, digits)
        val base = listOf("我丢了", "我丢", "我", "丢")
        assertEquals(listOf("我丢", "我丢了", "我丢！", "我", "丢", "其他"),
            UserShortcutIndex.insert(base, letters))
        assertEquals(emptyList<String>(), custom.matches("96348", emptySet(), "wodit").map { it.value })
    }
}
