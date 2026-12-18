/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyFuzzyTest {

    @Test
    fun variantsCoverDigraphsInitialsAndFinals() {
        assertTrue(NineKeyFuzzy.variants("zhong").contains("zong"))
        assertTrue(NineKeyFuzzy.variants("sheng").contains("seng"))
        assertTrue(NineKeyFuzzy.variants("chang").contains("cang"))
        assertTrue(NineKeyFuzzy.variants("ni").contains("li"))
        assertTrue(NineKeyFuzzy.variants("fen").contains("hen"))
        assertTrue(NineKeyFuzzy.variants("in").contains("ing"))
        assertTrue(NineKeyFuzzy.variants("en").contains("eng"))
        // Finals added for ian/iang, uan/uang and the ü/u spelling used by nine-key digits.
        assertTrue(NineKeyFuzzy.variants("xian").contains("xiang"))
        assertTrue(NineKeyFuzzy.variants("xiang").contains("xian"))
        assertTrue(NineKeyFuzzy.variants("huan").contains("huang"))
        assertTrue(NineKeyFuzzy.variants("lv").contains("lu"))
    }

    @Test
    fun variantsDoNotContainTheOriginalSpelling() {
        assertFalse(NineKeyFuzzy.variants("hao").contains("hao"))
        assertFalse(NineKeyFuzzy.variants("").isNotEmpty())
    }

    @Test
    fun initialsVariantsToggleNlAndFh() {
        assertTrue(NineKeyFuzzy.initialsVariants("nh").contains("lh"))
        assertTrue(NineKeyFuzzy.initialsVariants("lh").contains("nh"))
        assertTrue(NineKeyFuzzy.initialsVariants("fh").contains("hh"))
        assertEquals(emptyList<String>(), NineKeyFuzzy.initialsVariants("abc"))
    }

    @Test
    fun equivalenceAndPenalty() {
        assertTrue(NineKeyFuzzy.isFuzzyEquivalent("zong", "zhong"))
        assertTrue(NineKeyFuzzy.isFuzzyEquivalent("li", "ni"))
        assertFalse(NineKeyFuzzy.isFuzzyEquivalent("ni", "ni"))
        assertEquals(-1.5, NineKeyFuzzy.PENALTY, 0.0)
        assertEquals(NineKeyFuzzy.PENALTY, NineKeyScoring.FUZZY_PENALTY, 0.0)
    }

    @Test
    fun adaptiveGateOnlyExpandsWhileExactHitsAreSparse() {
        // 自适应：精确候选少（打错了）才扩模糊，够多时不再白跑索引查询。
        assertTrue(NineKeyFuzzy.shouldExpand(0))
        assertTrue(NineKeyFuzzy.shouldExpand(1))
        assertTrue(NineKeyFuzzy.shouldExpand(NineKeyFuzzy.ENOUGH_EXACT_HITS - 1))
        assertFalse(NineKeyFuzzy.shouldExpand(NineKeyFuzzy.ENOUGH_EXACT_HITS))
        assertFalse(NineKeyFuzzy.shouldExpand(NineKeyFuzzy.ENOUGH_EXACT_HITS + 10))
    }

    @Test
    fun exactHitsCountWordsFromExactSourceOnly() {
        // review 抓到的回归：键盘用 scored.size 当闸门，而 scored 早被 32 条 PREFIX 灌满，
        // 模糊音于是永久关闭。计数必须只看 EXACT 的**词**。
        val sources = mapOf(
            "厉害" to Source.EXACT,
            "李海" to Source.EXACT,
            "毒" to Source.EXACT,      // 单字页：不算「整词打准」
            "尼海" to Source.PREFIX,
            "尼亥" to Source.PREFIX,
            "你嗨" to Source.ABBREV,
            "泥海" to Source.FUZZY,
        )
        assertEquals(2, NineKeyFuzzy.exactWordHits(sources))
        assertTrue(NineKeyFuzzy.shouldExpand(NineKeyFuzzy.exactWordHits(sources)))
        // 32 条前缀 + 1 个精确词仍然是「稀疏」：模糊要继续跑。
        val crowded = (1..32).associate { "前缀$it" to Source.PREFIX } + ("厉害" to Source.EXACT)
        assertEquals(1, NineKeyFuzzy.exactWordHits(crowded))
        assertTrue(NineKeyFuzzy.shouldExpand(NineKeyFuzzy.exactWordHits(crowded)))
    }

    @Test
    fun gateIsTheOnlyEntryPointAndTakesSourcesNotCounts() {
        // 唯一入口的契约：开关关着就一律不扩；开着且精确词稀疏才扩。
        val crowded = (1..32).associate { "前缀$it" to Source.PREFIX } + ("厉害" to Source.EXACT)
        val enough = (1..NineKeyFuzzy.ENOUGH_EXACT_HITS).associate { "词$it" to Source.EXACT }
        assertFalse("开关关着不得扩模糊", NineKeyFuzzy.gate(false, crowded))
        assertTrue("32 条前缀 + 1 个精确词仍算稀疏", NineKeyFuzzy.gate(true, crowded))
        assertFalse("精确词够了就不扩", NineKeyFuzzy.gate(true, enough))
        assertTrue("空表（打错了）要扩", NineKeyFuzzy.gate(true, emptyMap()))
    }
}
