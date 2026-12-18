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
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 卡顿整改：下一词预测的三件事必须成立——命中不重算、词库重载后旧预测作废、容量有上限。
 * 这些断言是「单键主线程 <8ms」的间接证据：命中路径只有一次 HashMap 查找。
 */
class NineKeyPredictionCacheTest {

    private fun words(vararg values: String): List<String> = values.toList()

    @Test
    fun storesAndHitsWithinTheSameGeneration() {
        val cache = NineKeyPredictionCache()
        assertNull(cache.get("我们", 7))
        assertEquals(1, cache.misses())

        cache.put("我们", words("你们", "nim"), 7)

        val hit = cache.get("我们", 7)
        assertEquals(listOf("你们", "nim"), hit)
        assertEquals(1, cache.hits())
        assertEquals(1, cache.misses())
        assertEquals(1, cache.size())
    }

    @Test
    fun sameWordDifferentGenerationIsAStaleMiss() {
        val cache = NineKeyPredictionCache()
        cache.put("我们", words("你们"), 7)

        // 词库重载后 generation 变了：旧条目必须被丢掉，而不是把上一份词表的排序继续喂给候选条。
        assertNull(cache.get("我们", 8))
        assertEquals(1, cache.stale())
        assertEquals(0, cache.hits())
        assertEquals(0, cache.size())
    }

    @Test
    fun lruEvictsTheLeastRecentlyUsedWord() {
        val cache = NineKeyPredictionCache(capacity = 2)
        cache.put("a", words("A"), 1)
        cache.put("b", words("B"), 1)
        assertEquals(listOf("A"), cache.get("a", 1)) // a 变成最近使用

        cache.put("c", words("C"), 1)

        assertNull(cache.get("b", 1))
        assertEquals(listOf("A"), cache.get("a", 1))
        assertEquals(listOf("C"), cache.get("c", 1))
        assertEquals(2, cache.size())
    }

    @Test
    fun zeroCapacityStoresNothing() {
        val cache = NineKeyPredictionCache(capacity = 0)
        cache.put("a", words("A"), 1)
        assertNull(cache.get("a", 1))
        assertEquals(0, cache.size())
    }

    @Test
    fun returnedListIsTheCachedInstance() {
        // 按键路径上不该为一个已经算好的预测再复制一次列表。
        val cache = NineKeyPredictionCache()
        val computed = words("我们", "咱们")
        cache.put("我们", computed, 3)
        assertSame(computed, cache.get("我们", 3))
    }

    @Test
    fun clearDropsEntriesAndCounters() {
        val cache = NineKeyPredictionCache()
        cache.put("a", words("A"), 1)
        cache.get("a", 1)
        cache.get("missing", 1)

        cache.clear()

        assertEquals(0, cache.size())
        assertEquals(0, cache.hits())
        assertEquals(0, cache.misses())
        assertEquals(0, cache.stale())
    }
}
