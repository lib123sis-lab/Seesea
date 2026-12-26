// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import org.fcitx.fcitx5.android.input.candidates.horizontal.ReadingPresentation
import org.junit.Assert.*
import org.junit.Test

class PhraseRecallTest {
    private val table by lazy {
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        val source = File(assets, "lexicon/readings.tsv").useLines { SeeseaLexicon.parse(it) }
        CommonReadings.build(source.rows.asSequence(),
            File(assets, "ninekey/initials-priority.txt").readLines(), source.scores)
    }

    @Test fun fullReadingsLeadSingleCharacterFragmentsOnBothLayouts() {
        val cases = mapOf(
            "yiqishenghuo" to "一起生活", "hewei" to "何为", "suojian" to "所见",
            "yeshenghuo" to "夜生活", "liuwangou" to "溜完狗", "fahuan" to "法环",
            "guanxingzhe" to "观星者", "lianxiangyingyongshangdian" to "联想应用商店",
            "sunyanzi" to "孙燕姿", "henwenrou" to "很温柔", "chenjiaying" to "陈嘉映",
            "naliangbenshu" to "那两本书", "gaoxingjian" to "高行健", "zhetiao" to "这条",
            "jiahu" to "家户", "aaa" to "啊啊啊", "henguai" to "很乖", "nijia" to "你家"
        )
        for ((code, word) in cases) {
            val matches = table.lookup(code, false)
            val page = listOf("好", "哼", "的", "了", "者", word)
            assertEquals(code, word, matches.merge(page, false).first())
            assertEquals(code, "好", matches.merge(page, true).first())
            assertTrue(code, word in table.lookup(NineKeyCandidateRules.encodeDigits(code), false).exact)
        }
        assertTrue("很怪" in table.lookup("henguai", false).exact)
        assertTrue("遛完狗" in table.lookup("liuwangou", false).exact)
        assertTrue("发还" in table.lookup("fahuan", false).exact)
        assertTrue("何谓" in table.lookup("hewei", false).exact)
    }

    @Test fun initialMixedAndCorrectedWordsCarryTheirOwnTickets() {
        val slang = table.lookup("bbzl", false)
        assertEquals("绷不住了" to "蚌埠住了", slang.initialPair("bbzl"))
        assertNull(slang.excluding(setOf("蚌埠住了")).initialPair("bbzl"))
        val bbzl = slang.abbreviated
        assertTrue(bbzl.toString(), "蚌埠住了" in bbzl && "绷不住了" in bbzl)
        val code = "wyiwei"
        val mixed = table.lookup(code, false)
        assertEquals("我以为", table.partialLeader(code, mixed, "我"))
        for ((query, word) in mapOf("izdong" to "自动", "dzhaobudao" to "找不到", "hengqiang" to "很强")) {
            val matches = table.lookup(query, true)
            assertEquals(query, word, matches.correction)
            assertNull(table.lookup(query, false).correction)
            assertNull(matches.excluding(setOf(word)).correction)
            val words = listOf("的", "哼", "好")
            val (display, tickets) = ReadingPresentation.merge(matches, words,
                words.withIndex().associate { it.value to it.index }, intArrayOf(1, 2, 3),
                -115000, false, false, query)
            assertEquals(query, word, display.first())
            assertTrue(query, tickets.first() < 0)
        }
        assertNull(table.lookup("hengqiang", CorrectionPolicy(mask = 0)).correction)
    }

    @Test fun extraInitialDoesNotPromoteAmbiguousOrShortSuffixes() {
        val db = CommonReadings.build(sequenceOf("找不到\tzhao bu dao", "招不到\tzhao bu dao",
            "自动\tzi dong", "我以为\two yi wei", "我已为\two yi wei"))
        assertNull(db.lookup("dzhaobudao", true).correction)
        assertNull(db.lookup("dzidong", true).correction)
        assertNull(db.partialLeader("wyiwei", db.lookup("wyiwei", false), "我"))
    }
}
