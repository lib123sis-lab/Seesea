/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

class NineKeyFuzzyWeightTest {

    @Test
    fun fuzzySourceWeighsPointFiveFiveInMergedScore() {
        val collector = NineKeyCandidateBudget.Collector(8)
        collector.offer("好吧", 1.0, NineKeyRanking.Source.FUZZY)
        assertEquals(0.55, collector.scoreOf("好吧") ?: -1.0, 0.0001)
    }
}
