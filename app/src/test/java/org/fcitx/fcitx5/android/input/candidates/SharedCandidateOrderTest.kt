// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class SharedCandidateOrderTest {
    @Test fun numericTailPreservesLeaderPriorityAndFallbacks() {
        val rows = listOf("首选", "指定", "旧词", "低频")
        val pairs = listOf("常见" to "1234", "指定" to "4567", "旧词" to "4567")
        assertEquals(listOf("首选", "指定", "常见", "旧词", "低频"),
            SharedCandidateOrder.numericAlternatives(rows, pairs, mapOf("常见" to 8, "旧词" to 3), 2))
        assertEquals(rows, SharedCandidateOrder.numericAlternatives(rows, pairs, emptyMap(), 2))
    }
}
