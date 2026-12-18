/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinHomophoneCorrectorTest {
    private val syllables = mapOf(
        '在' to listOf("zai"), '再' to listOf("zai"),
        '加' to listOf("jia"), '家' to listOf("jia"),
        '做' to listOf("zuo"), '作' to listOf("zuo"),
        '是' to listOf("shi"), '事' to listOf("shi"),
        '时' to listOf("shi"), '十' to listOf("shi"),
        '后' to listOf("hou"), '候' to listOf("hou"),
        '我' to listOf("wo"), '们' to listOf("men"), '你' to listOf("ni"),
        '好' to listOf("hao"), '号' to listOf("hao"),
    )

    private fun key(word: String): String =
        word.map { syllables.getValue(it).single() }.joinToString("'")

    private fun corrector(vararg entries: PinyinHomophoneCorrector.Entry) = PinyinHomophoneCorrector(
        syllables,
        entries.groupBy { key(it.word) },
    )

    @Test
    fun replacesHomophoneSpanWithVocabularyWord() {
        val corrector = corrector(PinyinHomophoneCorrector.Entry("在家", 3.1))
        assertEquals("我们在家", corrector.correct("我们在加"))
    }

    @Test
    fun keepsOriginalWhenItIsTheBetterWord() {
        val corrector = corrector(
            PinyinHomophoneCorrector.Entry("在家", 2.5),
            PinyinHomophoneCorrector.Entry("在加", 3.5),
        )
        assertEquals("我们在加", corrector.correct("我们在加"))
    }

    @Test
    fun doesNotTouchLatinText() {
        val corrector = corrector(PinyinHomophoneCorrector.Entry("在家", 3.1))
        assertEquals("abc在加", corrector.correct("abc在加"))
    }

    @Test
    fun doesNotBridgePunctuation() {
        val corrector = corrector(PinyinHomophoneCorrector.Entry("在家", 3.1))
        assertEquals("在，加做是", corrector.correct("在，加做是"))
    }

    @Test
    fun respectsChangeBudgetForLongUtterances() {
        val corrector = corrector(PinyinHomophoneCorrector.Entry("在家", 3.1))
        val input = "在加在加在加在加在加在加在加在加"
        val corrected = corrector.correct(input)
        val changed = corrected.indices.count { corrected[it] != input[it] }
        assertTrue("changed=$changed", changed in 1..3)
    }

    @Test
    fun ignoresShortUtterances() {
        val corrector = corrector(PinyinHomophoneCorrector.Entry("在家", 3.1))
        assertEquals("在家", corrector.correct("在家"))
        assertEquals("再", corrector.correct("再"))
    }
}
