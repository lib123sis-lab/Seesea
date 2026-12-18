package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class NineKeyExactReadingTest {
    @Test fun completeSyllableLeadsAbbreviationsAndExplicitChoiceNarrowsBothPages() {
        val mixed = listOf("各部门", "😁", "干", "好")
        val gan = listOf("干", "感", "敢", "杆", "赶")
        val hao = listOf("好", "号", "毫")
        val auto = NineKeyExactReading.prioritize(gan, mixed, false)
        assertEquals(gan, auto.take(5))
        assertEquals(1, auto.count { it == "干" })
        assertEquals(gan, NineKeyExactReading.prioritize(gan, mixed, true))
        assertEquals(hao, NineKeyExactReading.prioritize(hao, mixed, true))
        assertSame(mixed, NineKeyExactReading.prioritize(emptyList(), mixed, false))
    }

    @Test fun ambiguousCodeKeepsEverydayCharactersAndCommonSurnames() {
        val pool = "无序组物需足务续族五虚租武许祖舞须阻午徐".map { it.toString() }
        val result = NineKeyExactReading.alternativeWindow(pool)
        assertEquals(14, result.size)
        assertTrue("徐" in result)
        assertEquals(pool.take(4), result.take(4))
    }

    @Test fun commonCharactersFromAnotherReadingStayOnTheFirstStrip() {
        val words = listOf("个", "格", "各", "歌", "哥", "合", "和", "喝")
        val result = NineKeyExactReading.conversational(words, listOf("合", "和", "喝"))
        assertEquals("个", result.first())
        assertTrue("和" in result.take(5))
        assertTrue("喝" in result.take(5))
        assertEquals(words.toSet(), result.toSet())
        assertEquals(words.size, result.size)
    }

    @Test fun unselectedReadingsHaveRoomAfterTheStrip() {
        val words = listOf("干", "感", "敢", "杆", "赶", "甘", "肝", "高")
        val merged = NineKeyExactReading.diversify(words, listOf("高", "好", "号"))
        assertEquals(words.take(5), merged.take(5))
        assertEquals(listOf("高", "好", "号"), merged.drop(5).take(3))
        assertEquals(1, merged.count { it == "高" })
        assertSame(words, NineKeyExactReading.diversify(words, emptyList()))
    }

    private fun encode(reading: String) = when(reading) { "fu", "du" -> "38"; "ni" -> "64"; else -> "" }

    @Test fun onlyExplicitSingleWholeReadingMatches() {
        assertTrue(NineKeyExactReading.eligible("38", "fu", 1, ::encode))
        assertTrue(NineKeyExactReading.eligible("38", "du", 1, ::encode))
        assertFalse(NineKeyExactReading.eligible("38", null, 1, ::encode))
        assertFalse(NineKeyExactReading.eligible("38", "fu", 2, ::encode))
        assertFalse(NineKeyExactReading.eligible("38", "ni", 1, ::encode))
        assertFalse(NineKeyExactReading.eligible("38", "f u", 1, ::encode))
        assertFalse(NineKeyExactReading.eligible("", "fu", 1, ::encode))
    }

    @Test fun delayedResultsDropOnNewChoiceEvenWithSameDigitsAndReading() {
        val owner = Any()
        val req = NineKeyExactReading.Request(5, 6, owner, 7, "38", "fu")
        fun check(epoch: Long = 5, session: Long = 6, connection: Any? = owner,
                  edit: Long = 7, code: String = "38", reading: String? = "fu") =
            NineKeyExactReading.current(req, epoch, session, connection, edit, code, reading)
        assertTrue(check())
        assertFalse(check(epoch = 6))
        assertFalse(check(session = 7))
        assertFalse(check(connection = Any()))
        assertFalse(check(connection = null))
        assertFalse(check(edit = 8))
        assertFalse(check(code = "3"))
        assertFalse(check(reading = "du"))
        assertFalse(check(reading = null))
    }

    @Test fun exactExtraConsumesWholeCodeOnlyForItsCurrentReading() {
        val words = listOf("服", "复")
        assertTrue(NineKeyExactReading.consumesWhole("38", "fu", "38", "38", "fu", words, "服"))
        assertFalse(NineKeyExactReading.consumesWhole("38", "du", "38", "38", "fu", words, "服"))
        assertFalse(NineKeyExactReading.consumesWhole("38", "fu", "3", "38", "fu", words, "服"))
        assertFalse(NineKeyExactReading.consumesWhole("38", "fu", "38", "38", "fu", words, "无"))
    }
}
