// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentContinuationTest {
    @Test fun multiSyllablePrefixNeedsAnExactBoundary() {
        val state = SegmentContinuation()
        state.update("gurenbuqi", "", "古人不欺")
        assertEquals("buqi", state.missingOnset("古人", "uqi") { _, _ -> "gu ren bu qi" })
        assertEquals(null, state.missingOnset("古人", "qi") { _, _ -> "gu ren bu qi" })
        assertEquals(null, state.missingOnset("故人", "uqi") { _, _ -> "gu ren bu qi" })
        state.update("buqi", "古人", null)
        assertEquals("qi", state.missingOnset("古人不", "i") { _, _ -> "bu qi" })
        state.update("q", "古人不", null)
        assertEquals(null, state.remaining("qi"))
    }

    @Test fun multiplePicksTrackOnlyTheCurrentSuffix() {
        val state = SegmentContinuation()
        state.update("gurenbuqi", "", "古人不欺")
        state.update("buqi", "古人", null)
        assertEquals("不欺", state.remaining("buqi"))
        state.update("qi", "古人不", null)
        assertEquals("欺", state.remaining("qi"))
        assertEquals(null, state.remaining("qu"))
        state.clear()
        assertEquals(null, state.remaining("qi"))
    }

    @Test fun onlyMoveMatchingLiveSuffix() {
        for ((code, word, rest) in listOf(
            Triple("beijing", "北京", "jing"), Triple("mama", "妈妈", "ma"),
            Triple("shanghai", "上海", "hai"), Triple("zhongguo", "中国", "guo"),
            Triple("guangzhou", "广州", "zhou"), Triple("changcheng", "长城", "cheng"),
            Triple("zhangda", "长大", "da"), Triple("yinhang", "银行", "hang"),
            Triple("yinyue", "音乐", "yue"), Triple("chongqing", "重庆", "qing"),
            Triple("kankan", "看看", "kan"), Triple("renren", "人人", "ren")
        )) {
            val state = SegmentContinuation()
            val texts = arrayOf("其他", word.drop(1))
            val ids = intArrayOf(10, 8)
            state.update(code, "", word)
            state.update(rest, word.take(1), null)
            assertEquals(1, state.match(rest, texts, ids))
            assertEquals(-1, state.match(rest, texts, intArrayOf(0, -1)))
            assertEquals(-1, state.match(rest + "a", texts, ids))
            state.clear()
            assertEquals(-1, state.match(rest, texts, ids))
        }
    }

    @Test fun repairOnlyMissingDictionaryOnset() {
        val state = SegmentContinuation()
        state.update("yinhang", "", "银行")
        assertEquals("hang", state.missingOnset("银", "ang") { _, _ -> "yin hang" })
        assertEquals(null, state.missingOnset("银", "hang") { _, _ -> "yin hang" })
        assertEquals(null, state.missingOnset("银", "ang") { _, _ -> null })
        assertEquals(null, state.missingOnset("引", "ang") { _, _ -> "yin hang" })
        state.update("changan", "", "长安")
        assertEquals(null, state.missingOnset("长", "an") { _, _ -> "chang an" })
        state.update("xian", "", "西安")
        assertEquals(null, state.missingOnset("西", "an") { _, _ -> "xi an" })
    }

    @Test fun rejectDifferentChoiceAndKeepMultipleSteps() {
        val state = SegmentContinuation()
        state.update("woaini", "", "我爱你")
        state.update("aini", "我", null)
        state.update("ni", "我爱", null)
        assertEquals(0, state.match("ni", arrayOf("你"), intArrayOf(2)))
        state.update("ni", "我碍", null)
        assertEquals(-1, state.match("ni", arrayOf("你"), intArrayOf(2)))
    }
}
