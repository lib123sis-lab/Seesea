// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.junit.Assert.*
import org.junit.Test

class ReadingAlternativesTest {
    @Test fun numericSwapRequiresSpellingAndUnambiguousFrequencyEvidence() {
        val rows = listOf("你好吗\tni hao ma", "拟好吗\tni hao ma")
        val index = CommonReadings.build(
            rows.asSequence(), frequencies = mapOf("你好吗" to 100, "拟好吗" to 99),
        )
        val spelling = CorrectionPolicy(near = false, spelling = true)
        val exact = index.lookup("6442662", spelling)
        assertEquals(listOf("你好吗", "拟好吗"), exact.exact)
        assertNull(exact.correction)
        val swapped = index.lookup("4642662", spelling)
        assertEquals("你好吗", swapped.correction)
        assertEquals(exact.exact, swapped.alternatives)
        assertNull(index.lookup("4642662", false).correction)
        assertSame(swapped, index.lookup("4642662", spelling))

        val tied = CommonReadings.build(
            rows.asSequence(), frequencies = mapOf("你好吗" to 100, "拟好吗" to 100),
        )
        assertNull(tied.lookup("4642662", spelling).correction)
    }

    @Test fun disabledInitialPairDoesNotLeakThroughCachedAlternatives() {
        val index = CommonReadings.build(sequenceOf("南京\tnan jing"))
        val enabled = CorrectionPolicy()
        val disabled = enabled.copy(mask = 0)
        val allowed = index.lookup("lanjing", enabled)
        assertTrue("南京" in allowed.alternatives)
        assertFalse("南京" in index.lookup("lanjing", disabled).words)
        assertSame(allowed, index.lookup("lanjing", enabled))
        index.trimQueries()
        assertEquals(allowed, index.lookup("lanjing", enabled))
    }
}
