/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.EmailLocalSuggestions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G84/G85 接线层：内核只返回「候选文本」，候选条怎么排、排几条由
 * [CandidateChipWiring] 决定。这五个用例覆盖接线承诺的四条硬约束：
 *
 * 1. 号码补全只在 ≥7 位时出现（否则 `138` 能对上半个通讯录）；
 * 2. 联系人姓名**绝不**进入候选文本（chip 文本只有号码）；
 * 3. 邮箱本地部分最多 2 条（内核上限，不放大）；
 * 4. 本地部分 × 域名最多 4 条（2 × 2，不是 2 × 8）；
 * 5. 没有命中时一条都不追加（不打扰既有 chip 顺序）。
 *
 * 纯 JVM：不启动 Android、不读联系人库。
 */
class ChipWiringTest {

    private val contacts = listOf(
        "张三" to "13812345678",
        "李四" to "+86 139-0000-1111",
        "王五" to "94687460000",
    )

    /** 1. 六位不给、七位才给：返回的是联系人里那条完整号码。 */
    @Test
    fun phoneChipOnlyAppearsFromSevenDigits() {
        assertTrue(CandidateChipWiring.phoneChips("138123", contacts).isEmpty())
        assertEquals(
            listOf("13812345678"),
            CandidateChipWiring.phoneChips("1381234", contacts)
        )
        // 九键的拼音 T9 编码形状不像号码（以 9 开头且不是 400/800/86），不补全，
        // 否则打 `wang` 时通讯录里的号码会混进拼音候选。
        assertTrue(CandidateChipWiring.phoneChips("9468746", contacts).isEmpty())
    }

    /** 2. 隐私：chip 文本只有号码，姓名一个字都不出现。 */
    @Test
    fun phoneChipTextNeverContainsContactName() {
        val chips = CandidateChipWiring.phoneChips("1381234", contacts)
        assertEquals(listOf("13812345678"), chips)
        assertTrue(chips.all { chip -> chip.all { it in '0'..'9' } })
        assertTrue(chips.none { it.contains("张三") || it.contains("张") })
        assertTrue(chips.none { it.contains("李四") || it.contains("李") })
    }

    /** 3. 邮箱本地部分沿用内核上限：最多两条（`zhang@`、`zhangwei@`）。 */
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

    /** 5. 无命中：号码前缀没对上联系人、本地部分切不动、`@` 不在 preedit 末尾都不追加。 */
    @Test
    fun noHitAppendsNoChip() {
        assertTrue(CandidateChipWiring.phoneChips("13900000000", contacts).isEmpty())
        assertTrue(CandidateChipWiring.phoneChips("", contacts).isEmpty())
        assertTrue(CandidateChipWiring.emailLocalChips("xian").isEmpty())
        assertTrue(CandidateChipWiring.emailLocalChips("zhang").isEmpty())
        assertTrue(CandidateChipWiring.emailLocalChips("").isEmpty())
        assertNull(CandidateChipWiring.lettersBeforeAt("zhangwei"))
        assertNull(CandidateChipWiring.lettersBeforeAt("zhang@qq"))
        assertEquals("zhangwei", CandidateChipWiring.lettersBeforeAt("zhangwei@"))
    }
}
