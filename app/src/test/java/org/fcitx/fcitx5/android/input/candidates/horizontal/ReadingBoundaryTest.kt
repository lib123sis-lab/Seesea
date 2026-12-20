// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class ReadingBoundaryTest {
    @Test fun fuzzyPairsTailsAndPolyphones() {
        val chars = mapOf("nai" to listOf("乃","奈","奶","耐"), "lai" to listOf("来","赖","耐"))
        val fence = ReadingBoundary("津津有味", listOf("jiang","nai","zhi","he"), chars::get, setOf("讲来"))
        for (w in listOf("津津有味而", "津津有味二", "将来只和", "将来之和", "将来")) assertTrue(w, fence.conflicts(w))
        for (w in listOf("将奈之何", "津津有味", "将耐", "姜奶", "讲来", "津津有味道", "将"))
            assertFalse(w, fence.conflicts(w))
        assertFalse(ReadingBoundary(null, emptyList(), { null }, emptySet()).conflicts("将来"))
    }
}
