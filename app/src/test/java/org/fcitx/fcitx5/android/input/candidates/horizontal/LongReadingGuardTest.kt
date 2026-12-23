// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CompositionQuality
import org.junit.Assert.*
import org.junit.Test

class LongReadingGuardTest {
    @Test fun editorAndEditIdentityArePartOfTheCacheKey() {
        val editor = Any()
        val current = DecodeTicket("shangban", 1, 10, 4, editor)
        assertTrue(current.matches(DecodeTicket("shangban", 1, 10, 4, editor)))
        assertFalse(current.matches(DecodeTicket("shangban", 1, 10, 5, editor)))
        assertFalse(current.matches(DecodeTicket("shangban", 1, 11, 4, editor)))
        assertFalse(current.matches(DecodeTicket("shangban", 1, 10, 4, Any())))
        assertFalse(current.matches(DecodeTicket("shangban", 2, 10, 4, editor)))
        assertFalse(current.matches(DecodeTicket("shangba", 1, 10, 4, editor)))
    }

    @Test fun finalNAndNgRequireMatchingReadings() {
        val readings = mapOf("我明天去伤疤" to "womingtianqushangba", "我明天去伤" to "womingtianqushang",
            "我明天去上班" to "womingtianqushangban", "我想去西安" to "woxiangquxian",
            "我想去西" to "woxiangquxi", "我今天吃饭" to "wojintianchifan", "我今天吃" to "wojintianchi")
        val syllables = mapOf("ba" to listOf("疤"), "ban" to listOf("班"), "an" to listOf("安"),
            "ang" to listOf("昂"), "fan" to listOf("饭"), "fang" to listOf("房"))
        val guard = LongReadingGuard("womingtianqushangban", readings::get, syllables::get)
        assertTrue(guard.stale("我明天去伤疤"))
        assertFalse(guard.stale("我明天去上班"))
        assertFalse(guard.stale("我明天"))
        assertFalse(guard.stale("班"))
        assertFalse(LongReadingGuard("womingtianqushangba", readings::get, syllables::get).stale("我明天去伤疤"))
        assertTrue(LongReadingGuard("wojintianchifang", readings::get, syllables::get).stale("我今天吃饭"))
        assertFalse(LongReadingGuard("woxiangquxiang", readings::get) { null }.stale("我想去西安"))
        assertFalse(LongReadingGuard("woxiangquxiang", readings::get) { listOf("安") }.stale("我想去西安"))
    }

    @Test fun rapidTypingKeepsOriginalSelectionTicketsAndProtectedCandidates() {
        val code = "womingtianqushangban"
        val previous = code.dropLast(1)
        val readings = mapOf("我明天去伤疤" to previous, "我明天去伤" to "womingtianqushang",
            "我明天去上班" to code)
        val guard = LongReadingGuard(code, readings::get, mapOf("ba" to listOf("疤"), "ban" to listOf("班"))::get)
        val words = listOf("我明天去伤疤", "我明天", "我明天去上班", "我", "我明天去上班")
        val tickets = listOf(39, 42, 65, 71, 82)
        val order = guard.order(words, { true }, { readings[it] == code }, previous)!!
        assertEquals(listOf(65, 42, 71, 82), order.map(tickets::get))
        assertEquals(listOf(1), guard.order(words.take(2), { true }, { false }, previous))
        assertNull(guard.order(words.take(2), { true }, { false }, "other"))
        assertNull(guard.order(words, { it != 0 }, { readings[it] == code }, previous))
        val deep = listOf(words.first()) + List(40) { "我" } + words[2]
        val next = guard.order(deep, { true }, { readings[it] == code }, previous)!!
        assertEquals(41, next.first())
        assertFalse(0 in next)
        assertNull(guard.order(words.take(1), { true }, { false }, previous))
    }

    @Test fun predicateNounSwapPreservesDictionaryAndPlaceNames() {
        val tags = mapOf("上班" to "v", "伤疤" to "n", "上海" to "ns", "学习" to "v", "雪梨" to "n")
        val q = CompositionQuality("我明天去上班", false, emptyList(), { false }, { false })
        for (frame in listOf("正在", "打算", "准备", "继续")) {
            val sentence = CompositionQuality("我" + frame + "学习", false, emptyList(), { false }, { false })
            assertTrue(sentence.weakPredicate("我" + frame + "雪梨", tags::get))
            assertFalse(sentence.weakPredicate("我" + frame + "上海", tags::get))
        }
        assertTrue(q.weakPredicate("我明天去伤疤", tags::get))
        assertFalse(q.weakPredicate("我明天去上海", tags::get))
        assertFalse(q.weakPredicate("我明天去上班", tags::get))
        assertFalse(CompositionQuality("我想学习", false, listOf("我想雪梨"), { false }, { false })
            .weakPredicate("我想雪梨", tags::get))
    }
}
