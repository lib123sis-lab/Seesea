// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PartialCommitJoinerTest {
    @Test fun preferMostRecentMatchingSuffix() {
        val joiner = PartialCommitJoiner()
        joiner.resolve("王", "wanglong", 100)
        joiner.resolve("陈", "chenlong", 101)
        assertEquals(PartialCommitJoiner.Joined("陈隆", "chenlong"), joiner.resolve("隆", "long", 102))
    }

    @Test fun staleAndFutureFragmentsCannotReappear() {
        for (time in listOf(99L, 4101L)) {
            val joiner = PartialCommitJoiner()
            assertNull(joiner.resolve("陈", "chenlong", 100))
            assertNull(joiner.resolve("隆", "long", time))
            assertNull(joiner.resolve("隆", "long", 101))
        }
    }
}
