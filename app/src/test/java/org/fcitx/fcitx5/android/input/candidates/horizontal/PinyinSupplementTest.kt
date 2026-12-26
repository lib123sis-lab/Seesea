// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.*
import org.junit.Test

class PinyinSupplementTest {
    private val readings = mapOf("美国" to "mei'guo", "难过" to "nan'guo", "你好" to "ni'hao",
        "迷航" to "mi'hang", "你还敢吃吗" to "ni'hai'gan'chi'ma")
    private val initials = NineKeyTable.of(mapOf(
        "64" to listOf("美国", "难过", "你好", "未知"),
        "64426" to listOf("你还敢吃吗")
    ))
    private val full = NineKeyFull.parse(sequenceOf("64426=迷好|mi'hao|你好|ni'hao|你好|ni'hao"))
    private val all = NineKeyAll.parse(sequenceOf("644264=迷航", "64426=你好"))

    private fun words(code: String, max: Int = 6) =
        PinyinSupplement.collect(code, max, full, initials, all, readings::get)

    @Test fun exactReadingsBeatNumericCollisionsBeforeTruncation() {
        assertEquals("64426", NineKeyCandidateRules.encodeDigits("nihao"))
        assertEquals(listOf("你好"), words("nihao", 1))
        assertEquals(listOf("你好"), words("nihao"))
        assertEquals(listOf("迷好"), words("mihao"))
        assertEquals(listOf("你好"), words("niha"))
        assertFalse("迷航" in words("niha"))
    }

    @Test fun initialsRequireTheActualLettersAndKeepTheOriginalNineKeyBucket() {
        assertEquals(listOf("你好"), words("nh"))
        assertEquals(listOf("美国"), words("mg"))
        assertFalse("美国" in words("ni"))
        assertFalse("未知" in words("wg"))
        assertEquals(listOf("美国", "难过", "你好", "未知"), initials.asMap()["64"])
    }

    @Test fun onlySupplementSparseLowercaseCompositions() {
        for (count in 0..2) assertTrue(PinyinSupplement.shouldQuery("ni", count))
        assertFalse(PinyinSupplement.shouldQuery("ni", 3))
        assertFalse(PinyinSupplement.shouldQuery("n", 0))
        assertFalse(PinyinSupplement.shouldQuery("64", 0))
        assertFalse(PinyinSupplement.shouldQuery("ni'hao", 1))
    }
}
