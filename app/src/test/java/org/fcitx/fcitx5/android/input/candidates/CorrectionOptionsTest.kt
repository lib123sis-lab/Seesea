// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.junit.Assert.*
import org.junit.Test

class CorrectionOptionsTest {
    private val table = CorrectionSearch(sequenceOf("上班\tshang'ban","没有\tmei'you","中国\tzhong'guo"))
    private fun finds(code: String, word: String, policy: CorrectionPolicy) =
        table.find(code,{ _, _ -> 0 },policy = policy).any { it.word == word }

    @Test fun decayAndNaturalRepetition() {
        assertEquals(2,AdaptiveCorrection.effective(4,60L,120L))
        assertEquals(0,AdaptiveCorrection.effective(5,0L,344L))
        assertEquals(3,AdaptiveCorrection.effective(3,108L,100L))
        assertTrue(AdaptiveCorrection.accidentalEcho("meiyyou","没有","没有有","meiyou"))
        assertFalse(AdaptiveCorrection.accidentalEcho("haolehaole","好了","好了好了","haole"))
        assertFalse(AdaptiveCorrection.accidentalEcho("meiyouyou","没有","没有有","meiyou"))
    }

    @Test fun properNamesRetainFullReadingsAcrossLayouts() {
        val entries = java.io.File("src/main/assets/lexicon/readings.tsv").readLines()
        val table = CommonReadings.build(entries.asSequence(),
            java.io.File("src/main/assets/ninekey/initials-priority.txt").readLines(),
            entries.associate { val f = it.split('\t'); f[0] to f[4].toInt() })
        val initial = listOf("53543","959","45","667","983")
        listOf("克尔凯郭尔" to "keerkaiguoer", "中科院" to "zhongkeyuan",
            "个旧" to "gejiu", "奈曼旗" to "naimanqi","王天放" to "wangtianfang").forEachIndexed { i,(name,code) ->
            for (key in listOf(code,NineKeyCandidateRules.encodeDigits(code))) {
                assertTrue("$key $name",name in table.lookup(key,false).exact)
            }
            val choices = table.lookup(initial[i],true).words
            val expanded = choices + table.extraInitials(initial[i],choices,emptySet())
            assertTrue("missing $name for ${initial[i]}", name in expanded)
        }
    }

    @Test fun combinations() {
        for (near in listOf(true,false)) for (spelling in listOf(true,false)) {
            val p = CorrectionPolicy(near,spelling)
            assertEquals(near,finds("shangbqn","上班",p))
            for (input in listOf("meiyuo","meiyyou","meiyu"))
                assertEquals(input,spelling,finds(input,"没有",p))
            assertFalse(finds("meiyou","没有",p))
            assertEquals(spelling,finds(NineKeyCandidateRules.encodeDigits("meiyyou"),"没有",p))
        }
    }

    @Test fun disabledPairsCannotReturnThroughSpelling() {
        val p = CorrectionPolicy(mask = 0)
        assertFalse(finds("zongguo","中国",p))
        assertTrue(finds("meiyuo","没有",p))
        assertTrue(finds("zongguo","中国",p.copy(mask = 1)))
        assertTrue(p.blockedPair("nanhai","lanhai"))
        assertTrue(p.blockedPair("gongyuan","gongyuang"))
        assertFalse(p.blockedPair("shangbqn","shangban"))
    }

    @Test fun independentBothDirections() {
        val pairs = listOf("zi" to "zhi","ci" to "chi","si" to "shi","lan" to "nan","fa" to "ha",
            "xian" to "xiang","guan" to "guang","ban" to "bang","chen" to "cheng","lin" to "ling")
        for (mask in 0..CorrectionPolicy.ALL) {
            val p = CorrectionPolicy(mask = mask)
            pairs.forEachIndexed { i,(a,b) ->
                val enabled = mask and (1 shl i) != 0
                assertEquals("$mask $a",enabled,!p.blockedPair(a,b))
                assertEquals("$mask $b",enabled,!p.blockedPair(b,a))
                assertEquals("$mask $a",enabled,p.permits(a,b))
                assertEquals("$mask $b",enabled,p.permits(b,a))
                if (enabled) assertEquals(1,p.direction(a,b)!! xor p.direction(b,a)!!)
            }
        }
    }
}
