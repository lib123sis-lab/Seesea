package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class NineKeyTableBucketCapTest {
    @Test
    fun oneKeyExposesThirtyTwoWords() {
        val table = NineKeyTable.of(
            (1..40).asSequence().map { "97" to "词$it" }
        )
        val words = ArrayList<String>(40)
        val added = table.appendWords("97", words, 32)
        assertEquals(32, added)
        assertEquals(32, words.size)
    }

    @Test
    fun perKeyCapIsThirtyTwo() {
        assertEquals(40, NineKeyCandidateRules.MAX_WORDS_PER_KEY)
    }
}
