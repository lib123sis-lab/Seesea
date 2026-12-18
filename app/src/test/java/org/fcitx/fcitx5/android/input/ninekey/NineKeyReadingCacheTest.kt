/*
 * Copyright (C) 2026 Penguin Lexicon
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.fcitx.fcitx5.android.input.ninekey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 卡顿整改：同一个候选在一次 `publishLocalCandidates` 里会被问 3–4 次读音，缓存后每个词只查
 * 一次表；查不到的词也要缓存（否则长串输入里未登录词每帧都重查一遍表）。
 */
class NineKeyReadingCacheTest {

    @Test
    fun repeatedLookupForTheSameWordComputesOnlyOnce() {
        val cache = NineKeyReadingCache()
        var calls = 0
        val compute = { _: String -> calls++; "wo'men" }

        assertEquals("wo'men", cache.pinyin("我们", 1, compute))
        assertEquals("wo'men", cache.pinyin("我们", 1, compute))
        assertEquals("wo'men", cache.pinyin("我们", 1, compute))

        assertEquals(1, calls)
        assertEquals(2, cache.hits())
        assertEquals(1, cache.misses())
    }

    @Test
    fun unknownWordIsCachedAsNull() {
        val cache = NineKeyReadingCache()
        var calls = 0
        val compute = { _: String -> calls++; null }

        assertNull(cache.pinyin("囧囧", 1, compute))
        assertNull(cache.pinyin("囧囧", 1, compute))

        // 未登录词走的是「查不到」的分支，但同样只查一次表。
        assertEquals(1, calls)
        assertEquals(1, cache.hits())
    }

    @Test
    fun lexiconReloadInvalidatesEveryCachedReading() {
        val cache = NineKeyReadingCache()
        var calls = 0
        val compute = { _: String -> calls++; "wo" }

        cache.pinyin("我", 1, compute)
        cache.pinyin("我", 1, compute)
        assertEquals(1, calls)

        // 词库重载：同一份拼音表已经不是原来那份，缓存连同计数一起清掉。
        cache.pinyin("我", 2, compute)
        assertEquals(2, calls)
        assertEquals(0, cache.hits())
        assertEquals(1, cache.misses())
    }

    @Test
    fun throwingComputerIsTreatedAsUnknown() {
        val cache = NineKeyReadingCache()
        assertNull(cache.pinyin("我们", 1) { throw IllegalStateException("corrupt index") })
        // 抛异常等价于「查不到」，同样占位缓存，避免坏词每次按键都重查一遍。
        assertNull(cache.pinyin("我们", 1) { throw IllegalStateException("corrupt index") })
        assertEquals(1, cache.size())
        assertEquals(1, cache.hits())
    }

    @Test
    fun capacityIsBounded() {
        val cache = NineKeyReadingCache(capacity = 2)
        cache.pinyin("a", 1) { "a" }
        cache.pinyin("b", 1) { "b" }
        cache.pinyin("c", 1) { "c" }

        assertEquals(2, cache.size())
    }

    @Test
    fun lruKeepsTheMostRecentlyUsedWord() {
        val cache = NineKeyReadingCache(capacity = 2)
        cache.pinyin("a", 1) { "a" }
        cache.pinyin("b", 1) { "b" }
        cache.pinyin("a", 1) { "a" } // a 变成最近使用

        var recomputed = false
        cache.pinyin("c", 1) { "c" }
        cache.pinyin("a", 1) { recomputed = true; "a" }

        assertEquals(false, recomputed)
    }

    @Test
    fun blankWordIsNotCached() {
        val cache = NineKeyReadingCache()
        var calls = 0
        assertNull(cache.pinyin("", 1) { calls++; "x" })
        assertEquals(0, calls)
        assertEquals(0, cache.size())
    }
}
