/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.emoji

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentEmojiTest {

    @Test
    fun newestEmojiComesFirst() {
        assertEquals(
            listOf("😀", "😁"),
            RecentEmoji.store(listOf("😁"), "😀")
        )
    }

    @Test
    fun duplicatesMoveToTheFrontInsteadOfRepeating() {
        assertEquals(
            listOf("😁", "😀"),
            RecentEmoji.store(listOf("😀", "😁"), "😁")
        )
    }

    @Test
    fun listIsCappedAtEight() {
        val previous = (1..8).map { "e$it" }
        val next = RecentEmoji.store(previous, "new")
        assertEquals(RecentEmoji.MAX_RECENT, next.size)
        assertEquals("new", next.first())
        assertEquals(listOf("new", "e1", "e2", "e3", "e4", "e5", "e6", "e7"), next)
    }

    @Test
    fun blankInputNeverEntersTheStore() {
        assertEquals(listOf("😀"), RecentEmoji.store(listOf("😀"), "   "))
        assertEquals(emptyList<String>(), RecentEmoji.store(emptyList(), ""))
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val values = listOf("😀", "👍", "🎉")
        assertEquals(values, RecentEmoji.parse(RecentEmoji.encode(values)))
        assertEquals(emptyList<String>(), RecentEmoji.parse(null))
        assertEquals(emptyList<String>(), RecentEmoji.parse(""))
        // 手工写入的重复/空段在读回时被清理，且仍受 8 条上限约束。
        assertEquals(
            listOf("a", "b"),
            RecentEmoji.parse("a\u0001b\u0001a\u0001")
        )
    }

    @Test
    fun preferenceKeysAreStable() {
        assertEquals("emoji_recent", RecentEmoji.PREF_FILE)
        assertEquals("emoji_recent", RecentEmoji.PREF_KEY)
        assertEquals(8, RecentEmoji.MAX_RECENT)
    }
}
