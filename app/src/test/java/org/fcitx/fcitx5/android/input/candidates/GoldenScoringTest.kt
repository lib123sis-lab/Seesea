package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 金线 fixture 的判定口径：`pinyin / expected top-1 / acceptable top-3 / category`。
 *
 * 这两条规则曾经被实现成「expected 是否在前三」，比 fixture 承诺的更严——
 * 当排序给出 fixture 自己标为 acceptable 的同义词时，本应算前三命中。
 * 这条测试把口径钉住，避免下一个人又按「只看 expected」去理解。
 */
class GoldenScoringTest {

    @Test
    fun topOneRequiresTheExpectedWordFirst() {
        assertTrue(GoldenScoring.isTop1Hit("大利", listOf("大利", "大荔", "妲己")))
        assertFalse(GoldenScoring.isTop1Hit("大利", listOf("大荔", "大利", "妲己")))
        assertFalse(GoldenScoring.isTop1Hit("大利", emptyList()))
    }

    @Test
    fun anyAcceptableWordInTheFirstThreeSlotsIsATopThreeHit() {
        val acceptable = listOf("法比奥", "发表", "达标")
        // 排序把 发表 放在首位：top-1 不中（expected 是 法比奥），但前三命中。
        val ranked = listOf("发表", "法比奥", "发飙", "达标")
        assertFalse(GoldenScoring.isTop1Hit("法比奥", ranked))
        assertTrue(GoldenScoring.isTop3Hit("法比奥", acceptable, ranked))
    }

    @Test
    fun acceptableWordsOutsideTheFirstThreeSlotsDoNotCount() {
        val acceptable = listOf("法比奥", "发表", "达标")
        assertFalse(GoldenScoring.isTop3Hit("法比奥", acceptable, listOf("发飙", "发标", "发镖", "发表")))
    }

    @Test
    fun expectedWordCountsEvenWhenTheAcceptableColumnOmitsIt() {
        // 老的三列/两列 fixture 会把 acceptable 读成空表。
        assertTrue(GoldenScoring.isTop3Hit("大连", emptyList(), listOf("大连", "大寮", "搭建")))
        assertTrue(GoldenScoring.acceptableWords("大连", emptyList()) == setOf("大连"))
    }

    @Test
    fun acceptedSetAlwaysContainsTheExpectedWord() {
        val accepted = GoldenScoring.acceptableWords("大利", listOf("大荔", "妲己"))
        assertTrue("大利" in accepted)
        assertTrue("大荔" in accepted)
    }
}
