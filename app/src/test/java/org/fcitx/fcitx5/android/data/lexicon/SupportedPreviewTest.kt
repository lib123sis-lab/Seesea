// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportedPreviewTest {
    private val table = MixedReadingIndex(sequenceOf(
        "新年快乐\txin'nian'kuai'le\t\tcommon-readings\t0",
        "设计\tshe'ji\t\tcommon-readings\t0",
        "分析\tfen'xi\t\tcommon-readings\t0",
        "分开\tfen'kai\t\tcommon-readings\t0",
        "开启\tkai'qi\t\tcommon-readings\t0",
        "其实\tqi'shi\t\tcommon-readings\t0",
        "精神\tjing'shen\t\tcommon-readings\t0",
        "具体\tju'ti\t\tcommon-readings\t0"))

    @Test fun weakButVerifiedPairNeedsIndependentFullSpellingAgreement() {
        val row = "所见\tsuo'jian\t日常词语\tverified-vocabulary\t1"
        val exact = MixedReadingIndex(sequenceOf(row))
        val peers = listOf("所见", "所建", "缩减")
        assertEquals(listOf("所见"), exact.supportedPreview("suojian", { peers }) { 0 })
        assertTrue(exact.supportedPreview("suojian", { peers.reversed() }) { 0 }.isEmpty())
        val collision = MixedReadingIndex(sequenceOf(row, "所建\tsuo'jian\t\tcommon-readings\t0"))
        assertTrue(collision.supportedPreview("suojian", { peers }) { 0 }.isEmpty())
    }

    @Test fun wholeInitialsNeedBothUniqueIndexesAndAllSyllables() {
        val exact: (String) -> List<String> = { if (it == "xinniankuaile") listOf("新年快乐") else emptyList() }
        assertEquals(listOf("新年快乐"), table.supportedPreview("xnkl", exact) { 0 })
        assertTrue(table.supportedPreview("xnkl", { emptyList() }) { 0 }.isEmpty())
        assertTrue(table.supportedPreview("xnkl", { listOf("新年快乐", "新年快了") }) { 0 }.isEmpty())
        for (code in listOf("xnk", "xink", "xnklx", "XNKL", "xnk1", "xnklei"))
            assertTrue(table.supportedPreview(code, exact) { 0 }.isEmpty())
        val collision = MixedReadingIndex(sequenceOf(
            "新年快乐\txin'nian'kuai'le\t\tcommon-readings\t0",
            "新娘哭了\txin'niang'ku'le\t\tcommon-readings\t0"))
        assertTrue(collision.supportedPreview("xnkl", exact) { 0 }.isEmpty())
    }

    @Test fun packedOrderAndIndependentFrequenciesMustAgree() {
        val words = listOf("身体", "审题", "神体", "身替")
        val scores = listOf(9000, 4000, 800, 100)
        fun preview(order: List<String> = words, counts: List<Int> = scores, code: String = "shenti") =
            table.supportedPreview(code, { order }) { counts[words.indexOf(it)] }
        assertEquals(words.take(3), preview())
        assertTrue(preview(order = words.reversed()).isEmpty())
        assertTrue(preview(order = words.take(2)).isEmpty())
        assertTrue(preview(counts = listOf(4000, 4000, 800, 100)).isEmpty())
        assertTrue(preview(counts = listOf(9000, 4000, 800, 5000)).isEmpty())
        assertTrue(preview(counts = listOf(9000, 4000, 0, 0)).isEmpty())
        assertTrue(preview(code = "xian").isEmpty())
        assertTrue(preview(code = "jing shen").isEmpty())
    }
}
