// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.junit.Assert.*
import org.junit.Test

class NineKeyCorrectionsTest {
    private fun hit(word: String, strong: Boolean = true) =
        AdaptiveCorrection.Hit(word, "64426", 86, 1, emptyList(), strong, false)

    @Test fun exactAndShortRunsKeepTheirFirstWord() {
        for ((code, locked) in listOf("64526" to false, "6452666" to true)) {
            val (words, added) = NineKeyCorrections.merge(code, listOf("米兰"), listOf(hit("你好")),
                { false }, { locked })
            assertEquals(listOf("米兰", "你好"), words)
            assertEquals(listOf("你好"), added.map { it.word })
        }
    }

    @Test fun segmentAndNativeLabelsNeverBecomeCorrections() {
        val original = listOf("米兰", "你")
        val (words, added) = NineKeyCorrections.merge("6452666", original,
            listOf("你", "米兰", "隐藏", "分段", "你好", "你好", "您好", "其他").map { hit(it) },
            { it in setOf("隐藏", "分段") }, { false })
        assertEquals(listOf("你好", "米兰", "你", "您好"), words)
        assertEquals(listOf("你好", "您好"), added.map { it.word })
    }

    @Test fun existingStrongReadingRetainsItsOriginalCommitPath() {
        val original = listOf("我", "我们", "我明天去上班")
        for (lock in listOf(false, true)) {
            val (rows, callbacks) = NineKeyCorrections.merge("96664826787426426", original,
                listOf(hit(original.last())), { false }, { lock && it == "我" })
            assertEquals(original.last(), rows[if (lock) 1 else 0])
            assertTrue(callbacks.isEmpty())
        }
    }

    @Test fun lowConfidenceStaysBehindTheFirstThree() {
        val original = listOf("甲", "乙", "丙", "丁")
        val (words, _) = NineKeyCorrections.merge("6452666", original, listOf(hit("你好", false)),
            { false }, { false })
        assertEquals(listOf("甲", "乙", "丙", "你好", "丁"), words)
        assertSame(original, NineKeyCorrections.merge("6452666", original,
            listOf(hit("你好")), { true }, { false }).first)
    }
}
