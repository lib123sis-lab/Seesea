/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.data.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidLearningDataRestoreTest {

    @Test
    fun mergePinnedKeepsExistingOrderAndAppendsNewWords() {
        val merged = AndroidLearningDataRestore.mergePinned(
            "ni\tnihao\tnibu\nhao\t好\n",
            "ni\tnihaoma\tnihao\nhao\t好吃\n"
        )
        assertEquals(
            listOf("ni\tnihao\tnibu\tnihaoma", "hao\t好\t好吃"),
            merged.lines().filter { it.isNotEmpty() }
        )
    }

    @Test
    fun mergePinnedCapsWordsPerCode() {
        val existing = "ni\t" + (1..8).joinToString("\t") { "old$it" }
        val incoming = "ni\tnew1\tnew2"
        val merged = AndroidLearningDataRestore.mergePinned(existing, incoming)
        assertEquals(8, merged.substringAfter('\t').split('\t').size)
    }

    @Test
    fun mergePinnedCapsCodes() {
        val existing = (1..120).joinToString("\n") { "c$it\tw$it" }
        val incoming = (1..10).joinToString("\n") { "n$it\tw$it" }
        val merged = AndroidLearningDataRestore.mergePinned(existing, incoming)
        assertEquals(120, merged.lines().count { it.isNotEmpty() })
    }

    @Test
    fun mergeLocksIncomingOverridesSameCode() {
        val merged = AndroidLearningDataRestore.mergeLocks(
            "4028\tt\nyi\tq\n",
            "4028\tw\tshi\n"
        )
        assertEquals(listOf("yi\tq", "4028\tw\tshi"), merged.lines().filter { it.isNotEmpty() })
    }

    @Test
    fun mergeLocksCapsEntries() {
        val existing = (1..200).joinToString("\n") { "c$it\tq" }
        val incoming = (1..10).joinToString("\n") { "n$it\tw" }
        val merged = AndroidLearningDataRestore.mergeLocks(existing, incoming)
        assertEquals(200, merged.lines().count { it.isNotEmpty() })
    }
}
