/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.emoji

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 二.7 收尾：从选择器（PickerWindow 的 emoji 网格）点选的表情也要进「最近表情」。
 *
 * 生产环境用 SharedPreferences，这里换成内存实现，验证记录顺序、去重、八条上限、二次会话
 * 读回与清除；另外单独覆盖「只有真 emoji 才记录」的判定——数字符号、颜文字、贴图都不该
 * 因为一次点选而挤进候选条上的 😊 最近列表。
 */
class RecentEmojiPickerTest {

    /** 两个会话共用一块「磁盘」，用来模拟进程重启后新建的 store。 */
    private class Disk(var content: String? = null, var usage: String? = null)

    private class MemoryStore(private val disk: Disk) : RecentEmoji.Store {
        var writes = 0
            private set

        override fun read(): String? = disk.content

        override fun write(content: String?) {
            disk.content = content
            writes++
        }

        override fun readUsage(): String? = disk.usage

        override fun writeUsage(content: String?) {
            disk.usage = content
        }
    }

    private fun newStore(disk: Disk = Disk()) = MemoryStore(disk)

    @Test
    fun pickingAnEmojiRecordsItNewestFirst() {
        val store = newStore()
        assertEquals(listOf("😀"), RecentEmoji.record(store, "😀"))
        assertEquals(listOf("👍", "😀"), RecentEmoji.record(store, "👍"))
        // 读回路径与记录路径共用同一块存储
        assertEquals(listOf("👍", "😀"), RecentEmoji.recent(store))
        assertEquals(2, store.writes)
    }

    @Test
    fun pickingTheSameEmojiAgainMovesItToTheFront() {
        val store = newStore()
        RecentEmoji.record(store, "😀")
        RecentEmoji.record(store, "😁")
        assertEquals(listOf("😀", "😁"), RecentEmoji.record(store, "😀"))
        assertEquals(2, RecentEmoji.recent(store).size)
    }

    @Test
    fun theRecentListNeverGrowsBeyondEight() {
        val store = newStore()
        for (index in 0 until 10) RecentEmoji.record(store, "e$index")
        val recent = RecentEmoji.recent(store)
        assertEquals(RecentEmoji.MAX_RECENT, recent.size)
        assertEquals("e9", recent.first())
        // 十次记录后留下的是 e9..e2，最旧的两条被挤掉
        assertEquals(listOf("e5", "e4", "e3", "e2"), recent.takeLast(4))
    }

    @Test
    fun aSecondSessionReadsBackWhatTheFirstWrote() {
        val disk = Disk()
        val first = MemoryStore(disk)
        RecentEmoji.record(first, "🎉")
        RecentEmoji.record(first, "🎂")
        // 新实例不共享内存状态，只能靠「磁盘」读回
        val second = MemoryStore(disk)
        assertEquals(listOf("🎂", "🎉"), RecentEmoji.recent(second))
        assertEquals(0, second.writes)
    }

    @Test
    fun onlyRealEmojiGlyphsAreRecorded() {
        assertTrue(RecentEmoji.looksLikeEmoji("😀"))
        assertTrue(RecentEmoji.looksLikeEmoji("👍🏻"))   // 肤色修饰符
        assertTrue(RecentEmoji.looksLikeEmoji("❤️"))    // 装饰符号
        assertTrue(RecentEmoji.looksLikeEmoji("⭐"))
        assertTrue(RecentEmoji.looksLikeEmoji("↔️"))

        assertFalse(RecentEmoji.looksLikeEmoji(""))
        assertFalse(RecentEmoji.looksLikeEmoji("   "))
        assertFalse(RecentEmoji.looksLikeEmoji("(^_^)"))  // 颜文字
        assertFalse(RecentEmoji.looksLikeEmoji("1"))
        assertFalse(RecentEmoji.looksLikeEmoji("#"))
        assertFalse(RecentEmoji.looksLikeEmoji("中国"))
        assertFalse(RecentEmoji.looksLikeEmoji("hello"))
    }

    @Test
    fun RecentEmojiOrderPrefersMostUsed() {
        val store = newStore()
        val now = 1_700_000_000_000L
        // 👍 用了三次，😀 只用了一次，但 😀 是「最近一次」——只按最近排序它会排第一。
        RecentEmoji.record(store, "👍", now - 3_000)
        RecentEmoji.record(store, "👍", now - 2_000)
        RecentEmoji.record(store, "👍", now - 1_000)
        RecentEmoji.record(store, "😀", now)
        assertEquals(listOf("😀", "👍"), RecentEmoji.recent(store))
        assertEquals(listOf("👍", "😀"), RecentEmoji.usageOrdered(store, now))
    }

    @Test
    fun heavilyUsedButStaleEmojiYieldsToFreshOne() {
        val day = 86_400_000L
        val now = 1_700_000_000_000L
        val old = now - 90 * day
        // 😀 历史上有 9 次，但 90 天没用过（9 × 0.125 = 1.125）；👍 只有 2 次但刚用过。
        val disk = Disk(
            content = RecentEmoji.encode(listOf("👍", "😀")),
            usage = "😀\t9\t$old\n👍\t2\t$now",
        )
        val store = MemoryStore(disk)
        assertEquals(listOf("👍", "😀"), RecentEmoji.usageOrdered(store, now))
        // 没有时间戳 / 不衰减时才会是旧结果，确认差异确实来自衰减
        assertEquals(listOf("😀", "👍"), RecentEmoji.usageOrdered(store, old))
    }

    @Test
    fun usageWithoutTimestampsKeepsTheRecentListOrder() {
        val disk = Disk(
            content = RecentEmoji.encode(listOf("😀", "👍")),
            usage = "😀\t1\t0\n👍\t1\t0",
        )
        val store = MemoryStore(disk)
        assertEquals(listOf("😀", "👍"), RecentEmoji.usageOrdered(store, 1_700_000_000_000L))
    }

    @Test
    fun clearDropsTheUsageTableToo() {
        val store = newStore()
        RecentEmoji.record(store, "😀")
        RecentEmoji.clear(store)
        assertNull(store.readUsage())
        assertEquals(emptyList<String>(), RecentEmoji.usageOrdered(store))
    }

    @Test
    fun blankPickIsIgnoredAndClearRemovesEverything() {
        val store = newStore()
        RecentEmoji.record(store, "😀")
        assertEquals(listOf("😀"), RecentEmoji.record(store, "   "))
        RecentEmoji.clear(store)
        assertEquals(emptyList<String>(), RecentEmoji.recent(store))
        assertNull(store.read())
    }
}
