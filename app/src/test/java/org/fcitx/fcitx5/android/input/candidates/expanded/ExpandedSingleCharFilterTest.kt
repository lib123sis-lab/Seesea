// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.expanded

import org.junit.Assert.assertEquals
import org.junit.Test

class ExpandedSingleCharFilterTest {
    @Test fun keepOriginalIndicesEvenWithDuplicatesAndSupplementaryCharacters() {
        val result = ExpandedSingleCharFilter.apply(
            listOf("你好", "你", "𠀀", "你", "好"), listOf(0, 7, 9, 13)
        )
        assertEquals(listOf("你", "𠀀", "你") to listOf(7, 9, 13), result)
    }

    @Test fun noCandidateWithoutAnIdentity() {
        assertEquals(emptyList<Int>(), ExpandedSingleCharFilter.apply(emptyList(), listOf(1)).second)
        assertEquals(emptyList<String>(), ExpandedSingleCharFilter.apply(listOf("你"), emptyList()).first)
    }
}
