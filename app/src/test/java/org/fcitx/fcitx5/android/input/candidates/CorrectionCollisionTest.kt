// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.data.lm.LmScores
import org.fcitx.fcitx5.android.data.lm.WordBigram
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CorrectionCollisionTest {
    private val none: (Int, Char) -> Int = { _, _ -> 0 }

    @Test fun twoLettersMustBeOneGapAndNotLearnedAsTouches() {
        val db = CorrectionSearch(sequenceOf("你好\tni'hao", "确定\tque'ding", "你好吗\tni'hao'ma"))
        for ((code, word) in listOf("nio" to "你好", "queng" to "确定", "nioma" to "你好吗")) {
            val hit = db.find(code, none).first()
            assertEquals(code, word, hit.word)
            assertEquals(2, hit.edits)
            assertTrue(hit.substitutions.isEmpty())
            assertFalse(hit.strong)
            assertFalse(hit.contextBackup)
            assertTrue(db.find(code, none, policy = CorrectionPolicy(spelling = false)).none { it.word == word })
        }
        assertEquals(-1, CorrectionSearch.missingPair("nho", "nihao"))
        assertTrue(db.find("nho", none).none { it.word == "你好" })
        assertTrue(db.find("ni", none).isEmpty())
        assertTrue(db.find("nih", none).none { it.word == "你好" })
    }

    @Test fun gapAlignmentMatchesBruteForceIncludingRepeatedLetters() {
        for (full in listOf("xiexie", "woaini", "shijian", "meiyou", "aaaaab", "abcdef")) {
            for (i in 0..full.length-2) {
                val code = full.removeRange(i, i + 2)
                val gap = CorrectionSearch.missingPair(code, full)
                assertTrue(gap in 0..code.length)
                assertEquals(code, full.removeRange(gap, gap + 2))
                for (j in code.indices) assertEquals(-1, CorrectionSearch.missingPair(
                    code.replaceRange(j, j + 1, "#"), full))
            }
        }
    }

    @Test fun sameMissingLettersAtDifferentOffsetsKeepBothReadings() {
        val db = CorrectionSearch(sequenceOf("亚欧大陆\tya'ou'da'lu", "欧亚大陆\tou'ya'da'lu"))
        val hits = db.find("oudalu", none)
        assertEquals(listOf("欧亚大陆", "亚欧大陆"), hits.map { it.word })
        assertTrue(hits.none { it.strong || it.contextBackup })
        assertFalse(CorrectionSearch.movedGap("oudalu", "ouyadalu", "meoudalu"))
        assertFalse(CorrectionSearch.movedGap("oudalu", "ouyadalu", "ouyadalu"))
    }

    @Test fun matchingSingleGapRetainsPriorityOverAHighFrequencyPair() {
        val db = CorrectionSearch(sequenceOf("佳能\tjia'neng\t\t\t64", "肩膀\tjian'bang\t\t\t1024"))
        val hits = db.find("jianng", none)
        assertEquals("佳能", hits.first().word)
        assertTrue(hits.any { it.word == "肩膀" })
    }

    private fun backup(db: CorrectionSearch, code: String, cue: String, word: String) {
        val hits = db.find(code, none, cue)
        assertEquals("$cue + $code -> $hits", listOf(word), hits.map { it.word })
        assertTrue(hits.single().contextBackup)
        assertFalse(hits.single().strong)
    }

    @Test fun exactSpellingOrInitialsNeedIndependentContextAndNeverAutoReplace() {
        val db = CorrectionSearch(File("src/main/assets/lexicon/readings.tsv").readLines().asSequence())
        for ((cue, code, word) in listOf(
            Triple("准备预订", "huyishi", "会议室"), Triple("毕业于", "huiyishi", "湖一师"),
            Triple("达成", "gongsi", "共识"), Triple("代入", "gongsi", "公式"),
            Triple("突发", "shiji", "事件"), Triple("付诸", "shiji", "实践"),
            Triple("节省", "shiji", "时间"), Triple("投资", "shouji", "收益"),
            Triple("从中", "shouji", "受益"), Triple("查看", "cljs", "产品介绍"),
            Triple("这套书", "cpjs", "查理九世"), Triple("吃得", "jnyw", "津津有味"),
            Triple("打开", "zfd", "支付宝"), Triple("预订", "hsy", "会议室"),
            Triple("毕业于", "hsy", "湖一师")
        )) {
            backup(db, code, cue, word)
            for (neutral in listOf(null, "", "无关", "$cue。", "$cue\n$code")) {
                assertTrue("$neutral + $code", db.find(code, none, neutral).isEmpty())
            }
        }
        for ((code, cue) in listOf("huyishi" to "毕业于", "huiyishi" to "预约",
                "cpjs" to "查看", "cljs" to "重读", "jjyw" to "看得"))
            assertTrue(db.find(code, none, cue).isEmpty())
    }

    @Test fun respectDisabledEditsEvenWithStrongContext() {
        val db = CorrectionSearch(sequenceOf("公式\tgong'shi", "公司\tgong'si", "时间\tshi'jian",
            "实际\tshi'ji", "收益\tshou'yi", "手机\tshou'ji"))
        assertTrue(db.find("gongsi", none, "代入", CorrectionPolicy(mask = 0)).isEmpty())
        assertTrue(db.find("shiji", none, "节省", CorrectionPolicy(spelling = false)).isEmpty())
        assertTrue(db.find("shouji", none, "投资", CorrectionPolicy(near = false)).isEmpty())
        assertTrue(db.find("shiji", none, "节省", CorrectionPolicy(false, false)).isEmpty())
    }

    @Test fun languageModelCanRecoverAnUnlistedPairButNotCrossSentenceBoundaries() {
        WordBigram.load(File("src/main/assets/ranking/word-bigram.bin")).use { lm ->
            assertTrue(lm.isLoaded)
            val db = CorrectionSearch(File("src/main/assets/lexicon/readings.tsv").readLines().asSequence()) { lm }
            backup(db, "shouyi", "红米", "手机")
            backup(db, "jisuanqi", "高性能", "计算机")
            backup(db, "xuexi", "高等专科", "学校")
            // Both 天主教 and 东正教 are strong followers. A small difference
            // in association is not enough to displace a valid abbreviation.
            assertTrue(db.find("bzj", none, "信奉").isEmpty())
            assertTrue(db.find("bjd", none, "在了").isEmpty())
            assertTrue(db.find("shouyi", none, "投资").isEmpty())
            assertTrue(db.find("shouyi", none, "红米。").isEmpty())
            assertTrue(db.find("shouyi", none, "红米\nshouyi").isEmpty())
        }
    }

    @Test fun neutralOrCompetingEvidenceRetainsTheLiteralCode() {
        val rows = listOf("学习\txue'xi", "学校\txue'xiao")
        for ((pair, literal) in listOf(0f to 0f, -2f to 0f, -1f to -1.1f, -0.5f to -0.5f)) {
            val db = CorrectionSearch(rows.asSequence()) {
                object : LmScores {
                    override fun unigram(word: String) = -4f
                    override fun bigram(prev: String, word: String) = if (word == "学校") pair else literal
                }
            }
            assertTrue(db.find("xuexi", none, "专科").isEmpty())
        }
        val db = CorrectionSearch(rows.asSequence()) { error("do not use the model without context") }
        assertTrue(db.find("xuexi", none).isEmpty())
    }
}
