// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.ranking.JiebaPos
import org.fcitx.fcitx5.android.input.candidates.sentence.SentenceBackupOrder
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SentenceBackupTest {
    @Test fun shippedTagsAndPartialCompositions() {
        JiebaPos.install { File("src/main/assets/$it").inputStream() }
        assertEquals("n", JiebaPos.current.posOf("表面"))
        assertEquals("v", JiebaPos.current.posOf("避免"))
        val table = NineKeyFull.fromPacked(File("src/main/assets/lexicon/full.slx")
            .inputStream().use { PackedReadings.read(it) }, emptyMap())
        table.warmPinyinIndex()
        val meal = CompositionQuality("我想吃饭", false, emptyList(), table.readyWordLookup()!!)
        assertTrue(meal.reject("我向吃饭"))
        assertFalse(meal.reject("我先吃饭"))
        assertFalse(meal.reject("我向老师"))
        val trip = CompositionQuality("我想去北京", false, emptyList(), table.readyWordLookup()!!)
        val options = listOf("我想去北京", "我想", "我相", "我", "我想去")
        assertEquals(4, trip.prefixSlot(options, 2) { true })
        assertEquals(3, trip.prefixSlot(options, 2) { it != 4 })
        assertNull(trip.prefixSlot(options, 2) { it != 2 })
        for ((head, bad) in listOf("我不明白" to listOf("我表面", "我并没"),
            "我想去北京" to listOf("我线", "我项"), "你明天来吗" to listOf("你线", "你项"))) {
            val q = CompositionQuality(head, head.length == 4, emptyList(), table.readyWordLookup()!!)
            for (word in bad) assertTrue(word, q.reject(word))
            for (word in listOf("我爸", "我学校", "你妈妈", "我想", "我想去", "我朋友", "我表明", "我避免", "你老师"))
                assertFalse(word, q.reject(word))
        }
    }

    @Test fun onlyComparableAlternativesMoveAndKeepTicketIdentity() {
        val pool = listOf("我去西安", "我去北京", "我去长安", "我去看看")
        val tokens = setOf("我", "去", "西安", "北京", "看看")
        val log = mutableListOf<List<String>>()
        val scores = SentenceBackupOrder.scores(pool, tokens::contains) {
            log.add(it)
            if (it.last() == "北京") -1.0 else -2.0
        }
        assertEquals(3, log.size)
        assertEquals(listOf("我","去","北京"), log[1])
        val words = listOf("我去看看","我去西安","我去","我去北京","我去长安")
        assertEquals(listOf(0,3,2,1,4), SentenceBackupOrder.order(words, scores) { it > 0 }!!.toList())
        assertNull(SentenceBackupOrder.order(words, scores) { it == 1 })
        assertNull(SentenceBackupOrder.order(words, scores.mapValues { it.value / 10 }) { true })
    }

    @Test fun missingScoresOrMismatchedBoundariesKeepOriginalOrder() {
        val pool = listOf("我去北京","明天出发")
        val tokens = setOf("我","去","北京","明天","出发")
        assertTrue(SentenceBackupOrder.scores(pool, tokens::contains) { error("incomparable") }.isEmpty())
        assertTrue(SentenceBackupOrder.scores(pool, { it.length == 1 }) { null }.isEmpty())
        assertTrue(SentenceBackupOrder.scores(pool, { it.length == 1 }) { 0.0 }.isEmpty())
    }
}
