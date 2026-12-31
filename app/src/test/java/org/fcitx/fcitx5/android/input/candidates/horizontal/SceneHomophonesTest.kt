// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.CommonReadings.Matches
import org.junit.Assert.*
import org.junit.Test

class SceneHomophonesTest {
    private fun enriched(word: String, existing: String, packed: List<String> = listOf(existing),
                         weight: Int = 1, hidden: Set<String> = emptySet()): Matches =
        SceneHomophones.enrich(Matches(listOf(word), emptyList(), emptyList()),
            existing, { weight }, { packed }, hidden::contains)

    @Test fun exactEstablishedWordsRemainAlongsideLowFrequencyAdditions() {
        val match = enriched("徐克", "许可")
        assertEquals(listOf("许可", "徐克"), match.exact)
        assertEquals(listOf("许可", "徐克", "许"), match.merge(listOf("许可", "许"), false))
        assertEquals(listOf("喧哗", "许鞍华"), enriched("许鞍华", "喧哗").exact)
        assertEquals(listOf("项目经理", "项目经历"), enriched("项目经历", "项目经理").exact)
        assertEquals(listOf("徐克", "许可"), match.merge(listOf("徐克", "许可"), true))
    }

    @Test fun packedIndexContainsTheSupplementAsWell() {
        for ((leader, extra) in listOf("许可" to "徐克", "喧哗" to "许鞍华", "项目经理" to "项目经历")) {
            val peers = listOf(leader, extra)
            assertEquals(peers, enriched(extra, leader, peers).exact)
            assertEquals(listOf(extra, leader), enriched(extra, extra, peers).exact)
            assertEquals(listOf(extra), enriched(extra, leader, peers, hidden = setOf(leader)).exact)
            assertEquals(listOf(extra), enriched(extra, extra, listOf(extra)).exact)
        }
    }

    @Test fun aPrefixOrHiddenPeerNeverBecomesTheDefault() {
        assertEquals(listOf("徐克", "许可"), enriched("徐克", "许", listOf("许可")).exact)
        assertEquals(listOf("徐克"), enriched("徐克", "许可", hidden = setOf("许可")).exact)
        assertEquals(listOf("徐克"), enriched("徐克", "许可", weight = 105).exact)
        val match = enriched("力冈", "李刚", listOf("李港", "李钢", "礼岗", "离岗", "离港"))
        assertEquals(5, match.exact.size)
        assertTrue("李钢" in match.exact)
        assertEquals("力冈", match.exact.first())
    }
}
