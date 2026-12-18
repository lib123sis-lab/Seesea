/*
 * Copyright (C) 2025 The Fcitx5 for Android Authors. All Rights Reserved.
 *
 * 卡顿整改（P 段）的单槽缓存语义。一次按键会被重发多次 publishLocalCandidates()，重发的输入串
 * 完全相同，所以「同键复用」必须成立；反过来，键一变、被显式作废或 reset 之后就一定要重算，
 * 否则候选会停在上一轮。
 *
 * 这是纯 JVM 测试：不碰 View、不碰 SharedPreferences，也不做任何计时断言。
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeySlotMemoTest {

    @Test
    fun sameLabelReusesTheComputedValue() {
        val memo = NineKeySlotMemo<List<String>>()
        var computed = 0
        repeat(3) {
            val value = memo.get("12") {
                computed++
                listOf("我们")
            }
            assertEquals(listOf("我们"), value)
        }
        assertEquals(1, computed)
        assertEquals(2, memo.hitCount)
        assertEquals(1, memo.missCount)
        assertEquals(3, memo.hitCount + memo.missCount)
    }

    @Test
    fun nullResultsAreCachedToo() {
        // 「这一串确实没有分段计划」也是结果：不缓存的话每键都要重跑一次 DP。
        val memo = NineKeySlotMemo<String>()
        var computed = 0
        repeat(2) {
            val value = memo.get("9999") {
                computed++
                null
            }
            assertNull(value)
        }
        assertEquals(1, computed)
        assertEquals(1, memo.hitCount)
        assertTrue(memo.isCached)
    }

    @Test
    fun differentLabelRecomputes() {
        val memo = NineKeySlotMemo<String>()
        memo.get("12") { "a" }
        val seen = memo.get("13") { "b" }!!
        assertEquals("b", seen)
        // 键一变就必须重算：两次调用是两个不同的键，所以是 0 命中、2 次未命中。
        assertEquals(0, memo.hitCount)
        assertEquals(2, memo.missCount)
    }

    @Test
    fun invalidateForcesTheNextCallToRecompute() {
        // 上屏/忘记词汇之后候选必须重算，所以失效之后不能再返回旧表。
        val memo = NineKeySlotMemo<List<String>>()
        memo.get("5469264") { listOf("我想") }
        memo.invalidate()
        assertFalse(memo.isCached)
        val next = memo.get("5469264") { listOf("我们") }
        assertEquals(listOf("我们"), next)
    }

    @Test
    fun emptyAndNonEmptyResultsDoNotLeakAcrossLabels() {
        val memo = NineKeySlotMemo<List<String>>()
        val empty = memo.get("2") { emptyList() }
        assertTrue(empty!!.isEmpty())
        val filled = memo.get("22") { listOf("阿坝") }
        assertEquals(listOf("阿坝"), filled)
    }

    @Test
    fun countersTrackHitsAndMisses() {
        val memo = NineKeySlotMemo<String>()
        memo.get("a") { "1" }
        memo.get("a") { "2" }
        memo.get("b") { "3" }
        assertEquals(1, memo.hitCount)
        assertEquals(2, memo.missCount)
    }

    @Test
    fun resetClearsValueAndCounters() {
        val memo = NineKeySlotMemo<String>()
        memo.get("x") { "y" }
        memo.reset()
        assertFalse(memo.isCached)
        assertEquals(0, memo.hitCount)
        assertEquals(0, memo.missCount)
        // reset 之后同样的键必须重新计算。
        var computed = 0
        memo.get("x") {
            computed++
            "z"
        }
        assertEquals(1, computed)
    }

    @Test
    fun computeIsInvokedExactlyOncePerMiss() {
        val memo = NineKeySlotMemo<Int>()
        val calls = ArrayList<String>()
        memo.get("first") {
            calls += "first"
            1
        }
        memo.get("first") {
            calls += "first"
            1
        }
        memo.get("second") {
            calls += "second"
            2
        }
        assertEquals(listOf("first", "second"), calls)
    }
}
