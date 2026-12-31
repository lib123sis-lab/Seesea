// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.fcitx.fcitx5.android.data.lexicon.MixedReadingIndex
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneVocabularyTest {
    private val assets = File("src/main/assets")

    @Test fun newSpellingsCannotHijackUnrelatedButFullyTypedPhrases() {
        val lexicon = File(assets, "lexicon/readings.tsv").useLines { SeeseaLexicon.parse(it) }
        val index = CorrectionSearch(lexicon.rows.asSequence())
        val directions = index.find("qingwenzenmequ", { _, _ -> 0 })
        assertTrue("Do not rewrite the destination verb: $directions", directions.none { it.strong })
        for (letters in listOf("koushuziliao", "xianfachugao", "yiwenduizhao", "duiyouyaoqing",
            "jianpanzhouti", "wanshangquna")) {
            val distant = index.find(letters, { _, _ -> 0 }).filter { it.edits >= 3 }
            assertTrue("$letters $distant", distant.isEmpty())
        }
    }

    @Test fun allSceneReadingsAreSelectableByLettersAndDigits() {
        val lexicon = File(assets, "lexicon/readings.tsv").useLines { SeeseaLexicon.parse(it) }
        val table = CommonReadings.build(lexicon.rows.asSequence(), frequencies = lexicon.scores)
        val mixed = MixedReadingIndex(lexicon.rows.asSequence())
        val rows = File(assets, "dictionaries/verified-vocabulary.tsv").readLines()
            .dropWhile { !it.startsWith("# 场景补录") }.drop(1)
        assertTrue(rows.size >= 1600)
        for (line in rows) {
            val (word, pinyin) = line.split('\t')
            val letters = pinyin.replace("'", "")
            val digits = NineKeyCandidateRules.encodeDigits(letters)
            assertTrue("$word / $letters", mixed.lookup(letters, false).any { it.word == word && !it.typo })
            for (code in listOf(letters, digits)) {
                assertEquals("$word / $code", 1, table.exactWords(code).count { it == word })
            }
        }
    }

    @Test fun correctedInitialsDoNotOverwriteExistingDigitShortcuts() {
        val shortcuts = File(assets, "ninekey/t9-abbrev.tsv").readLines().toSet()
        val letters = File(assets, "pinyin/abbrev-letters.tsv").readLines().toSet()
        val table = CommonReadings.build(File(assets, "lexicon/readings.tsv").readLines().asSequence())
        for ((code, added, original) in listOf(
            Triple("bqca", "丙炔草胺", "丑时参拜"), Triple("dqec", "丁炔二醇", "丁巳复辟"),
            Triple("dqes", "丁炔二酸", "丁瑟尔穹"), Triple("btfd", "不同凡调", "伯托尔德"),
        )) {
            val digits = NineKeyCandidateRules.encodeDigits(code)
            assertTrue("$code\t$added\t1" in letters)
            assertTrue("$digits\t$original" in shortcuts)
            assertTrue(table.initialWords(digits).any { it.first == added })
        }
    }

    @Test fun correctedPolyphonesKeepBothLayoutsConsistent() {
        val rows = File(assets, "lexicon/readings.tsv").readLines()
        val table = CommonReadings.build(rows.asSequence())
        for ((word, code) in listOf(
            "密码重置" to "mimachongzhi", "版本校勘" to "banbenjiaokan",
            "晚上睡不着" to "wanshangshuibuzhao", "还没收到货" to "haimeishoudaohuo",
            "充电宝还不了" to "chongdianbaohuanbuliao", "纳什均衡" to "nashijunheng",
        )) {
            assertTrue(word in table.exactWords(code))
            assertTrue(word in table.exactWords(NineKeyCandidateRules.encodeDigits(code)))
        }
    }
}
