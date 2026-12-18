/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.fcitx.fcitx5.android.input.ninekey.NineKeyReadingShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #1/#12: a run without any full-syllable split must still publish shorthand words, and a run
 * polluted with letters/punctuation must degrade to its digits instead of disappearing.
 */
class NineKeyShorthandFallbackTest {

    private fun asset(path: String): File {
        val candidates = listOf(
            File("src/main/assets/$path"),
            File("app/src/main/assets/$path")
        )
        return candidates.firstOrNull { it.exists() } ?: error("asset not found: $path")
    }

    private fun indexTable(): NineKeyTable = asset("usr/share/fcitx5/pinyin/t9-index.txt")
        .useLines { lines -> NineKeyCandidateRules.parseIndexTable(lines) }

    private fun abbrevTable(): NineKeyTable = asset("ninekey/t9-abbrev.tsv")
        .useLines { lines -> NineKeyCandidateRules.parseAbbrevTable(lines) }

    private fun phrases(): NineKeyTable = asset("usr/share/fcitx5/pinyin/customphrase")
        .useLines { lines -> NineKeyCandidateRules.parsePhrasesTable(lines) }

    private fun english(): NineKeyTable = asset("usr/share/fcitx5/pinyin/t9-en.txt")
        .useLines { lines -> NineKeyCandidateRules.parseEnglishTable(lines) }

    @Test
    fun digitsOnlyKeepsNineKeyDigits() {
        assertEquals("97", NineKeyCandidateRules.digitsOnly("97a"))
        assertEquals("97", NineKeyCandidateRules.digitsOnly("9 7"))
        assertEquals("975", NineKeyCandidateRules.digitsOnly("97a5"))
        assertEquals("", NineKeyCandidateRules.digitsOnly("abc"))
    }

    @Test
    fun shippedTablesResolveShorthandWords() {
        val fallback = NineKeyCandidateRules.shorthandFallback(
            digits = "97",
            phrases = phrases(),
            index = indexTable(),
            english = english(),
            abbrev = abbrevTable(),
        )
        assertTrue("97 should resolve 战双/战双帕弥什, got $fallback", fallback.contains("战双"))

        val can = NineKeyCandidateRules.shorthandFallback(
            digits = "5259",
            phrases = phrases(),
            index = indexTable(),
            english = english(),
            abbrev = abbrevTable(),
        )
        assertTrue("5259 should resolve 可不可以, got $can", can.contains("可不可以"))

        val kierkegaard = NineKeyCandidateRules.shorthandFallback(
            digits = "53543",
            phrases = phrases(),
            index = indexTable(),
            english = english(),
            abbrev = abbrevTable(),
        )
        assertTrue(
            "53543 should resolve 克尔凯郭尔, got $kierkegaard",
            kierkegaard.contains("克尔凯郭尔")
        )
    }

    @Test
    fun exactIndexBucketSurvivesWithoutAbbreviation() {
        // 57 has no dedicated abbreviation entry; the index bucket must still answer it.
        val fallback = NineKeyCandidateRules.shorthandFallback(
            digits = "57",
            phrases = phrases(),
            index = indexTable(),
            english = english(),
            abbrev = abbrevTable(),
        )
        assertFalse("57 lost its index words: $fallback", fallback.isEmpty())
        assertTrue("57 should contain 沮丧, got $fallback", fallback.contains("沮丧"))
    }

    @Test
    fun pollutedRunFallsBackToItsDigits() {
        val fallback = NineKeyCandidateRules.shorthandFallback(
            digits = "97a",
            phrases = phrases(),
            index = indexTable(),
            english = english(),
            abbrev = abbrevTable(),
        )
        assertTrue("97a should degrade to 97, got $fallback", fallback.contains("战双"))
    }

    @Test
    fun sixDigitAbbreviationResolvesKongfuziJiushuwang() {
        // 用户回归：九键 539579（kfzjsw）必须能出「孔夫子旧书网」。
        // abbrev 表按 key 精确查，6 位键没有额外的位数上限；数据侧补行即可。
        val words = NineKeyCandidateRules.shorthandFallback(
            digits = "539579",
            phrases = phrases(),
            index = indexTable(),
            english = english(),
            abbrev = abbrevTable(),
            limit = 8,
        )
        assertTrue("539579 must hit 孔夫子旧书网, got $words", words.contains("孔夫子旧书网"))
    }

    @Test
    fun sixDigitAbbreviationSurvivesTheReadingShapeFilter() {
        // 键盘侧先用 abbrev 表取词，再过 keepExactShapes；孔夫子旧书网的读音是
        // kong'fu'zi'jiu'shu'wang，首字母码正好 539579，因此必须按 INITIALS 放行。
        val out = ArrayList<String>()
        abbrevTable().appendWords("539579", out, 8)
        val full = asset("usr/share/fcitx5/pinyin/t9-full.txt")
            .useLines { lines -> NineKeyFull.parse(lines) }
        NineKeyReadingShape.keepExact(out, "539579", full)
        assertTrue("539579 must survive the shape filter, got $out", out.contains("孔夫子旧书网"))
    }

    private fun fullTable(): NineKeyFull = asset("usr/share/fcitx5/pinyin/t9-full.txt")
        .useLines { lines -> NineKeyFull.parse(lines) }

    @Test
    fun exactFullPinyinOutranksInitialCoincidenceWords() {
        // 用户回归：九键 28926 的 index 桶装的是「船体型表面/侧头锡伯鲶/北屯文昌庙/阿特希埃梅」
        // 这类五音节首字母巧合，而 buyao 的整词在 t9-full 的同一个 28926 桶首位。
        // 传 full 之后必须先是「不要」，不能是首字母巧合。
        val fallback = NineKeyCandidateRules.shorthandFallback(
            digits = "28926",
            phrases = phrases(),
            index = indexTable(),
            english = english(),
            abbrev = abbrevTable(),
            full = fullTable(),
            limit = 8,
        )
        assertEquals("不要", fallback.first())
    }

    @Test
    fun withoutFullTableTheLegacyIndexOrderIsKept() {
        // full = null 时行为必须与改动前逐字一致（老调用方兼容性）。
        val digits = "28926"
        val withFull = NineKeyCandidateRules.shorthandFallback(
            digits = digits,
            phrases = phrases(),
            index = indexTable(),
            english = english(),
            abbrev = abbrevTable(),
            full = fullTable(),
            limit = 8,
        )
        val legacy = NineKeyCandidateRules.shorthandFallback(
            digits = digits,
            phrases = phrases(),
            index = indexTable(),
            english = english(),
            abbrev = abbrevTable(),
            limit = 8,
        )
        assertEquals("船体型表面", legacy.first())
        assertFalse(withFull == legacy)
        // 老顺序里 full 表压根没被查过，所以「不要」不在候选里；这正是本次改掉的行为。
        assertFalse("legacy should not contain the exact word, got $legacy", legacy.contains("不要"))
    }

    @Test
    fun abbreviationsOutrankGenericIndexWords() {
        val abbrev = NineKeyTable.of(sequenceOf("97" to "战双"))
        val index = NineKeyTable.of(sequenceOf("97" to "测试词"))
        val fallback = NineKeyCandidateRules.shorthandFallback(
            digits = "97",
            phrases = NineKeyTable.EMPTY,
            index = index,
            english = NineKeyTable.EMPTY,
            abbrev = abbrev,
        )
        assertEquals(listOf("战双", "测试词"), fallback.take(2))
    }
}
