/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.EmailLocalSuggestions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Email-local suggestions and the two-domain display limit. */
class ChipWiringTest {

    @Test
    fun emailLocalPartsAreCappedAtTwo() {
        val parts = EmailLocalSuggestions.suggest("zhangwei")
        assertEquals(listOf("zhang@", "zhangwei@"), parts)
        assertTrue(parts.size <= CandidateChipWiring.MAX_LOCAL_PARTS)
        assertTrue(CandidateChipWiring.emailLocalChips("zhangwei").size <= 4)
    }

    /** 4. 组合硬顶 4 条：2 个本地部分 × 2 个域名，不随域表 8 个而膨胀。 */
    @Test
    fun localPartAndDomainCombinationsNeverExceedFour() {
        val chips = CandidateChipWiring.emailLocalChips("zhangwei")
        assertEquals(4, chips.size)
        assertEquals(4, chips.distinct().size)
        assertEquals(
            listOf(
                "zhang@qq.com",
                "zhang@gmail.com",
                "zhangwei@qq.com",
                "zhangwei@gmail.com",
            ),
            chips
        )
        val locals = chips.map { it.substringBefore('@') }.toSet()
        val domains = chips.map { it.substringAfter('@') }.toSet()
        assertEquals(setOf("zhang", "zhangwei"), locals)
        assertEquals(setOf("qq.com", "gmail.com"), domains)
    }

    /** 5. 无命中：本地部分切不动、`@` 不在 preedit 末尾都不追加。 */
    @Test
    fun noHitAppendsNoChip() {
        assertTrue(CandidateChipWiring.emailLocalChips("xian").isEmpty())
        assertTrue(CandidateChipWiring.emailLocalChips("zhang").isEmpty())
        assertTrue(CandidateChipWiring.emailLocalChips("").isEmpty())
        assertNull(CandidateChipWiring.lettersBeforeAt("zhangwei"))
        assertNull(CandidateChipWiring.lettersBeforeAt("zhang@qq"))
        assertEquals("zhangwei", CandidateChipWiring.lettersBeforeAt("zhangwei@"))
    }
}
