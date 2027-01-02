/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateSourceSkeletonTest {

    @Test
    fun clipboardUsesPreeditPrefix() {
        val source = ClipboardSource { prefix, _ -> listOf("$prefix-会议纪要") }
        val items = source.query(null, "十月", 4)
        assertEquals("十月-会议纪要", items.single().text)
        assertEquals(CandidateSession.Origin.CLIPBOARD, items.single().origin)
    }

    @Test
    fun emojiUsesCodeAsLookupKey() {
        val source = EmojiSource { key, _ -> if (key == "43") listOf("😊") else emptyList() }
        assertEquals("😊", source.query("43", "he", 4).single().text)
        assertEquals(CandidateSession.Origin.EMOJI, source.query("43", "he", 4).single().origin)
        assertTrue(source.query("99", "he", 4).isEmpty())
    }

    @Test
    fun zeroLimitYieldsNothing() {
        val source = ClipboardSource { _, _ -> listOf("张三") }
        assertTrue(source.query("zs", "张", 0).isEmpty())
    }
}
