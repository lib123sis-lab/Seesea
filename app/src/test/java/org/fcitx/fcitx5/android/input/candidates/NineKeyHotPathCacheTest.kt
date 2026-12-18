/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 279：打字热路径上新增/扩容的几处缓存必须与未缓存路径逐项等价。
 *
 * 这些只在 JVM 上跑，不碰 Android 运行时：
 * - [NineKeyTable.appendWords] 的 `code -> words` LRU；
 * - [NineKeyFull.appendPrefix] 带读音时的「词 + 读音」对 LRU（旧实现为不错位而完全绕过缓存）；
 * - [NineKeySlotMemo] 从单槽升到小 LRU 之后的淘汰语义。
 */
class NineKeyHotPathCacheTest {

    private fun indexEntries(): Sequence<Pair<String, String>> = sequenceOf(
        "974" to "我是",
        "974" to "握手",
        "975" to "就是",
        "976" to "结束",
    )

    private fun fullLines(): Sequence<String> = sequenceOf(
        "5328=可不可以|ke'bu'ke'yi",
        "53285=考不考虑|kao'bu'kao'lv",
        "53286=可不可|ke'bu'ke",
        "532853=口不口|kou'bu'kou",
    )

    @Test
    fun appendWordsCacheMatchesTheUncachedTable() {
        val table = NineKeyTable.of(indexEntries())
        val first = ArrayList<String>()
        assertEquals(2, table.appendWords("974", first, 8))
        assertEquals(listOf("我是", "握手"), first)

        val second = ArrayList<String>()
        assertEquals(2, table.appendWords("974", second, 8))
        assertEquals(first, second)
        assertTrue("expected the per-table bucket LRU to be used", table.wordCache.hits() >= 1)

        // 新鲜表（无缓存）给出同样的顺序。
        val fresh = NineKeyTable.of(indexEntries())
        val reference = ArrayList<String>()
        fresh.appendWords("974", reference, 8)
        assertEquals(reference, second)
    }

    @Test
    fun appendWordsCacheKeepsMaxAndMissingKeySemantics() {
        val table = NineKeyTable.of(indexEntries())
        val capped = ArrayList<String>()
        assertEquals(1, table.appendWords("974", capped, 1))
        assertEquals(listOf("我是"), capped)

        val missing = ArrayList<String>()
        assertEquals(0, table.appendWords("999", missing, 8))
        assertTrue(missing.isEmpty())
        // 空结果也缓存，但下一次仍然返回 0。
        assertEquals(0, table.appendWords("999", ArrayList(), 8))
        assertTrue(table.wordCache.hits() >= 1)
    }

    @Test
    fun appendPrefixWithPinyinUsesThePairCacheWithoutTouchingTheWordCache() {
        val full = NineKeyFull.parse(fullLines())
        val firstWords = ArrayList<String>()
        val firstPinyins = ArrayList<String>()
        val added = full.appendPrefix("5328", firstWords, firstPinyins, 10)
        assertEquals(4, added)
        assertEquals(added, firstPinyins.size)

        val cachedWords = ArrayList<String>()
        val cachedPinyins = ArrayList<String>()
        assertEquals(added, full.appendPrefix("5328", cachedWords, cachedPinyins, 10))
        assertEquals(firstWords, cachedWords)
        assertEquals(firstPinyins, cachedPinyins)
        assertTrue(full.prefixPairCache.hits() >= 1)
        // 读音列不能和纯词缓存混用（既有 256 回归继续成立）。
        assertEquals(0, full.prefixCache.hits())

        // 与新鲜表的未缓存结果逐项一致。
        val fresh = NineKeyFull.parse(fullLines())
        val referenceWords = ArrayList<String>()
        val referencePinyins = ArrayList<String>()
        fresh.appendPrefix("5328", referenceWords, referencePinyins, 10)
        assertEquals(referenceWords, cachedWords)
        assertEquals(referencePinyins, cachedPinyins)
    }

    @Test
    fun appendPrefixWithPinyinDedupesAgainstTheCallerList() {
        val full = NineKeyFull.parse(fullLines())
        val words = ArrayList<String>()
        val pinyins = ArrayList<String>()
        words.add("可不可以")
        val added = full.appendPrefix("5328", words, pinyins, 10)
        // 已存在的词不再重复追加，读音列也不会因此错位。
        assertEquals(3, added)
        assertEquals(added, pinyins.size)
        assertEquals(4, words.size)
        assertTrue(pinyins.none { it == "ke'bu'ke'yi" })
    }

    @Test
    fun slotMemoEvictsTheLeastRecentlyUsedEntry() {
        val memo = NineKeySlotMemo<String>(capacity = 3)
        assertEquals("A", memo.get("a") { "A" })
        assertEquals("B", memo.get("b") { "B" })
        assertEquals("C", memo.get("c") { "C" })
        // 命中 a 之后 LRU 顺序变成 b, c, a；插入 d 应淘汰 b。
        assertEquals("A", memo.get("a") { "hit" })
        assertEquals(1, memo.hitCount)
        assertEquals("D", memo.get("d") { "D" })
        assertTrue(memo.contains("a"))
        assertTrue(memo.contains("c"))
        assertTrue(memo.contains("d"))
        assertFalse(memo.contains("b"))
        assertEquals(4, memo.hitCount + memo.missCount - 1)
    }

    @Test
    fun slotMemoStillCachesNullResultsAcrossCapacity() {
        val memo = NineKeySlotMemo<String>(capacity = 2)
        var computed = 0
        repeat(2) {
            val value = memo.get("9999") {
                computed++
                null
            }
            assertEquals(null, value)
        }
        assertEquals(1, computed)
        assertEquals(1, memo.hitCount)
        assertTrue(memo.isCached)
    }
}
