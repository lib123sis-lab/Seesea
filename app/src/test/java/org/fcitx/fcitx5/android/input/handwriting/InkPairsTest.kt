// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class InkPairsTest {
    private fun table(vararg words: String): InkPairs {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { stream ->
            stream.writeInt(0x49505031)
            stream.writeInt(words.size)
            for (word in words) stream.writeInt((word[0].code shl 16) or word[1].code)
        }
        return InkPairs(bytes.toByteArray().inputStream())
    }

    @Test fun handlesUpperHalfOfUnsignedKeys() {
        val pairs = table("中文", "输入")
        assertTrue(pairs.support("中", "文") > 0)
        assertTrue(pairs.support("输", "入") > 0)
        assertEquals(0.0, pairs.support("输入", "法"), 0.0)
        assertEquals(0.0, pairs.support("文", "中"), 0.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsortedTable() {
        table("输入", "中文")
    }

    @Test fun bundledTableLoads() {
        InkPairs(java.io.File("src/main/assets/handwriting/ink-pairs.bin").inputStream())
    }
}
