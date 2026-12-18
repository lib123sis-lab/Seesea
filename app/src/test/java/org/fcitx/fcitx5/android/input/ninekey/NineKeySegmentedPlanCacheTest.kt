/*
 * Copyright (C) 2025 The Fcitx5 for Android Authors. All Rights Reserved.
 *
 * G76 ③：分段计划的小 LRU（数字串 + 词表代次）。
 *
 * 一次分段 DP 是 64–87ms，而快打时数字串会来回震荡（退格一位又打回来、同一帧重发）。这里验证
 * 同串同代次直接复用、代次变了必须重算（词表热重载后旧 plan 会引用已经不存在的词）、空计划
 * 也要缓存、以及只保留 4 槽。
 *
 * 纯 JVM 测试：不碰 View、不碰词表，也不做计时断言。
 */

package org.fcitx.fcitx5.android.input.ninekey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeySegmentedPlanCacheTest {

    private fun plan(digits: String) = NineKeySegmentedCandidates.Plan(digits, emptyList())

    @Test
    fun sameDigitsAndGenerationReuseThePlan() {
        val cache = NineKeySegmentedPlanCache()
        var computed = 0
        val first = cache.get("5468", generation = 3) {
            computed++
            plan("5468")
        }
        val second = cache.get("5468", generation = 3) {
            computed++
            plan("5468")
        }

        assertSame(first, second)
        assertEquals(1, computed)
        assertEquals(1, cache.hitCount)
        assertEquals(1, cache.missCount)
        assertTrue(cache.contains("5468", 3))
    }

    @Test
    fun differentGenerationMisses() {
        val cache = NineKeySegmentedPlanCache()
        var computed = 0
        val old = cache.get("5468", generation = 1) {
            computed++
            plan("5468")
        }
        val fresh = cache.get("5468", generation = 2) {
            computed++
            plan("5468")
        }

        assertNotSame(old, fresh)
        assertEquals(2, computed)
        assertEquals(0, cache.hitCount)
    }

    @Test
    fun nullPlanIsCachedToo() {
        // 「这一串确实没有分段」也是结果：不缓存的话每键都要重跑一遍 DP。
        val cache = NineKeySegmentedPlanCache()
        var computed = 0
        repeat(2) {
            assertNull(
                cache.get("9999", generation = 0) {
                    computed++
                    null
                }
            )
        }

        assertEquals(1, computed)
        assertTrue(cache.contains("9999", 0))
        assertNull(cache.peek("9999", 0))
    }

    @Test
    fun peekAndContainsDoNotComputeOrLeakMissesIntoSemantics() {
        val cache = NineKeySegmentedPlanCache()
        assertFalse(cache.contains("1234", 0))
        assertNull(cache.peek("1234", 0))
        assertEquals(0, cache.missCount)

        val stored = plan("1234")
        cache.put("1234", 0, stored)
        assertSame(stored, cache.peek("1234", 0))
    }

    @Test
    fun keepsOnlyFourSlots() {
        val cache = NineKeySegmentedPlanCache()
        (1..5).forEach { digits -> cache.put("$digits", 0, plan("$digits")) }

        assertFalse(cache.contains("1", 0))
        (2..5).forEach { digits -> assertTrue(cache.contains("$digits", 0)) }
        assertEquals(4, (1..5).count { cache.contains("$it", 0) })
    }

    @Test
    fun invalidateDropsEverySlot() {
        val cache = NineKeySegmentedPlanCache()
        cache.put("5468", 0, plan("5468"))
        cache.put("54684", 0, plan("54684"))
        cache.invalidate()

        assertFalse(cache.contains("5468", 0))
        assertFalse(cache.contains("54684", 0))
    }
}
