/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.ranking.PredictionOptions

import org.junit.Assert.*
import org.junit.Test

class PredictionOptionsTest {
    @Test fun nineKeyRequiresAnExplicitOptIn() {
        assertFalse(PredictionOptions.resolve(true, null, null).enabled)
        assertTrue(PredictionOptions.resolve(false, null, null).next)
        for (nine in listOf(false, true)) {
            assertFalse(PredictionOptions.resolve(nine, false, false).enabled)
            assertTrue(PredictionOptions.resolve(nine, true, false).enabled)
            assertTrue(PredictionOptions.resolve(nine, false, true).enabled)
        }
    }

    @Test fun noPunctuationFallbackAfterChineseCommit() {
        for (nine in listOf(true, false)) {
            val options = PredictionOptions.resolve(nine, true, true)
            assertTrue(options.words("哈哈哈", listOf("好", "，", "。")).isEmpty())
            assertTrue(options.words("测试", listOf("，", "。")).none { it == "，" || it == "。" })
            assertFalse(PredictionOptions.restoreToolbar("妈妈"))
        }
    }

    @Test fun onlyEnabledSourcesAndNoRepeatedDatePrefix() {
        val predicted = listOf("见", "见", "你好", "下雨", "上班")
        for (nine in listOf(false, true)) {
            assertEquals(listOf("见","你好","下雨"),
                PredictionOptions.resolve(nine,true,false).words("明天", predicted))
            assertTrue(PredictionOptions.resolve(nine,false,false).words("明天", predicted).isEmpty())
            val typed = PredictionOptions.resolve(nine,false,true).words("明天", predicted)
            assertEquals("上午", typed.first())
            assertFalse("见" in typed)
            assertFalse(PredictionOptions.resolve(nine,false,true).words("明天上午", predicted)
                .any { it.startsWith("明天") })
            val both = PredictionOptions.resolve(nine,true,true).words("明天", predicted)
            assertEquals(listOf("上午", "下午", "晚上"), both)
        }
    }

    @Test fun oldTapCannotCommitAnIdenticalSuggestionOrCrossLayouts() {
        val w = PredictionWindow()
        val conn = Any()
        val old = w.begin(1,2,conn,10)
        val fresh = w.begin(1,2,conn,20)
        assertTrue(w.complete(fresh,1,2,conn,21,true,listOf("见")))
        assertFalse(w.canSelect(old,0,"见",1,2,conn,22,true))
        assertFalse(w.canSelect(fresh,0,"见",1,2,conn,22,false))
        assertFalse(w.canSelect(fresh,1,"见",1,2,conn,22,true))
        assertTrue(w.canSelect(fresh,0,"见",1,2,conn,22,true))
        assertFalse(w.canSelect(fresh,0,"见",1,2,conn,30020,true))
    }
}
