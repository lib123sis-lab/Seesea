/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import org.junit.Assert.assertEquals
import org.junit.Test

class VocabularySearchTest {
    @Test fun utf8OrderingAndPrefixBoundaries() {
        val words = listOf("a", "abc", "中文", "你", "你好", "😊")
        val blob = words.joinToString("").encodeToByteArray()
        val offsets = words.runningFold(0) { n, word -> n + word.encodeToByteArray().size }.toIntArray()
        for (word in words + listOf("", "ab", "中", "你好啊", "😊😊")) {
            val probe = word.encodeToByteArray()
            val result = VocabularySearch.find(offsets, probe) { start, n ->
                VocabularySearch.comparePrefixBytes(probe, n) { blob[start + it] }
            }
            assertEquals(word, words.indexOf(word), result)
        }
    }

    @Test fun malformedOffsetsNeverRead() {
        for (offsets in listOf(intArrayOf(0), intArrayOf(2, 1), intArrayOf(-1, 3), intArrayOf(0, 7, 3))) {
            assertEquals(-1, VocabularySearch.find(offsets, byteArrayOf(1)) { _, _ -> error("invalid read") })
        }
    }
}
