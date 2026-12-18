// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class OffensiveWordsTest {
    @Test fun variantsAndBoundaries() {
        for (word in listOf("去你媽的", "傻Ｂ", "傻·逼", "ＣＮＭ", "T.M.D", "狗雜種", "真是個王八蛋", "Fuck you!", "他媽的！", "腦殘", "傻\u200b逼")) {
            assertTrue(word, OffensiveWords.blocks(word, true))
            assertFalse(word, OffensiveWords.blocks(word, false))
        }
        for (word in listOf("USB", "class", "妈妈的手", "操作", "逼近", "几把椅子", "沙雕艺术", "我日常使用", "脑瘫康复", "鸡巴掌大", "草原", "滚动")) {
            assertFalse(word, OffensiveWords.blocks(word, true))
        }
    }

    @Test fun filterKeepsNativeIndicesAndManualHidesIndependent() {
        val raw = arrayOf("傻逼", "沙壁", "沙比", "傻", "逼")
        val ids = intArrayOf(2, 7, 11, 13, 18)
        val manual = setOf("沙壁")
        val on = HiddenCandidateRules.visible(raw, ids, manual, offensive = true)
        assertArrayEquals(arrayOf("沙比", "傻", "逼"), on.texts)
        assertArrayEquals(intArrayOf(11, 13, 18), on.nativeIndices)
        assertTrue(OffensiveWords.blocks(raw[0], true))
        assertTrue(OffensiveWords.blocks("大傻逼", true))
        assertFalse(OffensiveWords.blocks("逼近", true))
        assertFalse(OffensiveWords.blocks(raw[0], false))
        val off = HiddenCandidateRules.visible(raw, ids, manual)
        assertArrayEquals(intArrayOf(2, 11, 13, 18), off.nativeIndices)
    }

    @org.junit.Test fun expandedInsultDoesNotBlockUnrelatedWords() {
        for (word in listOf("别鸡巴逗", "别鸡巴逗了好吗", "別雞巴逗了")) {
            org.junit.Assert.assertTrue(OffensiveWords.blocks(word, true))
            org.junit.Assert.assertFalse(OffensiveWords.blocks(word, false))
        }
        org.junit.Assert.assertFalse(OffensiveWords.blocks("笔记本电脑", true))
    }
}
