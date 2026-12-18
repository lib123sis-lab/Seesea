// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnedWordIndexTest {
    @Test fun droppingLastAliasRemovesPromotionAndLookupTogether() {
        val index = LearnedWordIndex()
        val word = "夸克"
        val candidates = listOf("其他", "其次", word)
        fun select(code: String): LearnedWordIndex.Key {
            val key = LearnedWordIndex.Key(code, word)
            val row = LearnedWordIndex.Row(1.0, 100L, 1).apply { lastTapMs = 100L }
            index.addRowLocked(key, row)
            index.rememberTap(word, row)
            return key
        }
        val first = select("kuake")
        val second = select("58253")
        assertEquals(2 to 0, index.sharedMove(candidates, "kk", 101L))
        index.removeRowLocked(first)
        assertNull(index.keysFor("kuake"))
        assertEquals(2 to 1, index.sharedMove(candidates, "kk", 101L))
        index.removeRowLocked(second)
        assertNull(index.sharedMove(candidates, "kk", 101L))
        assertTrue(index.relatedCodesLocked("58").isEmpty())
    }

    @Test fun persistencePreservesOrderAndRejectsInvalidCounts() {
        val index = LearnedWordIndex()
        val lines = listOf("ni\t你\t1.0\t10", "hao\t好\t2.5\t20")
        lines.forEach {
            val (key, row) = requireNotNull(LearningTableCodec.parse(it))
            index.addRowLocked(key, row)
        }
        assertNull(LearningTableCodec.parse("ni\t你\tNaN\t10"))
        assertEquals(lines.reversed().joinToString("\n", postfix = "\n"), LearningTableCodec.serialize(index.rows))
        index.clear()
        assertEquals("", LearningTableCodec.serialize(index.rows))
        assertNull(index.keysFor("ni"))
    }
}
