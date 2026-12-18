/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class NineKeyEmojiTest {

    @Test
    fun appendsEmojiForShorthand() {
        val table = NineKeyEmoji.forTests(mapOf("75" to listOf("🤔")))
        val out = ArrayList<String>()
        assertEquals(1, table.append("75", out, 2))
        assertEquals(listOf("🤔"), out)
    }

    @Test
    fun capsTailAtTwoEmoji() {
        val table = NineKeyEmoji.forTests(mapOf("666" to listOf("😄", "😁", "😀")))
        val out = ArrayList<String>()
        assertEquals(2, table.append("666", out, 2))
        assertEquals(listOf("😄", "😁"), out)
    }

    @Test
    fun unknownCodeAddsNothing() {
        val out = ArrayList<String>()
        assertEquals(0, NineKeyEmoji.forTests(emptyMap()).append("75", out, 2))
    }

    /** 真机反馈：九键 97（xs）应出 🤣，95（xk）应出 😂。 */
    @Test
    fun builtinShortPhrasesResolveThroughTheirDigitCodes() {
        val table = NineKeyEmoji.forBuiltinAliasTests()
        val smiley = ArrayList<String>()
        assertEquals(1, table.append("97", smiley, 2))
        assertEquals(listOf("🤣"), smiley)
        val laugh = ArrayList<String>()
        assertEquals(1, table.append("95", laugh, 2))
        assertEquals(listOf("😂"), laugh)
    }
}
