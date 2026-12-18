/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JiebaPosTest {

    private val table = JiebaPos.parse(
        """
        # char<TAB>pos
        明天	t
        谢谢	v
        天气	n
        """.trimIndent()
    )

    @Test
    fun parsesKnownEntriesAndSkipsHeader() {
        assertEquals(3, table.size)
        assertEquals("t", table.posOf("明天"))
        assertEquals("v", table.posOf("谢谢"))
        assertEquals("n", table.posOf("天气"))
        assertNull(table.posOf("不存在"))
        assertTrue(table.has("天气"))
        assertFalse(table.has("抱歉"))
    }

    @Test
    fun placeholderCoversClosedClasses() {
        assertEquals("t", JiebaPos.PLACEHOLDER.posOf("今天"))
        assertEquals("v", JiebaPos.PLACEHOLDER.posOf("等于"))
        assertEquals("l", JiebaPos.PLACEHOLDER.posOf("你好"))
    }

    @Test
    fun loadFallsBackToPlaceholderWhenAssetIsMissing() {
        assertEquals(JiebaPos.PLACEHOLDER.size, JiebaPos.load { null }.size)
        val loaded = JiebaPos.load { "明天\tt".byteInputStream() }
        assertEquals("t", loaded.posOf("明天"))
    }

    @Test
    fun parseTextAcceptsWholeDocument() {
        val parsed = JiebaPos.parse("天气\tn\n\n# comment\n谢谢\tv\n")
        assertEquals("n", parsed.posOf("天气"))
        assertEquals("v", parsed.posOf("谢谢"))
    }
}
