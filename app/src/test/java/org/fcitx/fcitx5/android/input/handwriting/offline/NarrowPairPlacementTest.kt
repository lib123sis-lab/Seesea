// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.*
import org.junit.Test

class NarrowPairPlacementTest {
    @Test fun neverCreateOrDisplaceAnExistingLeaderOrTail() {
        val limit = HandwritingFusion.SCROLLABLE_LIMIT
        val base = (0 until limit).map { (0x4e00 + it).toChar().toString() }
        for (n in 0..limit) {
            val choices = base.take(n)
            val result = HandwritingFusion.withNarrowPair(choices, "明星")
            assertEquals(choices, result.take(n))
            if (n in 1 until limit) assertEquals(choices + "明星", result)
            else assertSame(choices, result)
            assertSame(choices, HandwritingFusion.withNarrowPair(choices, null))
            assertSame(choices, HandwritingFusion.withNarrowPair(choices, "星"))
        }
    }

    @Test fun neverDuplicateOrCompeteWithExistingPhrases() {
        for (base in listOf(listOf("星", "明星"), listOf("明天", "星"), listOf("星", "明天")))
            assertSame(base, HandwritingFusion.withNarrowPair(base, "明星"))
        assertEquals(listOf("𠀁", "明星"), HandwritingFusion.withNarrowPair(listOf("𠀁"), "明星"))
    }
}
