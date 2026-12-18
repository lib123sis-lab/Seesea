/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneCompletionTest {

    private val contacts = listOf(
        "张三" to "13812345678",
        "李四" to "13987654321",
        "王五" to "15012345678",
        "赵六" to "18812345678",
        "钱七" to "17712345678",
    )

    @Test
    fun prefixOfAKnownNumberCompletesIt() {
        assertEquals(listOf("13812345678"), PhoneCompletion.suggest("1381234", contacts))
        // 号码在通讯录里可能带空格/横线：比较前丢掉非数字，返回的仍是纯数字。
        assertEquals(
            listOf("13812345678"),
            PhoneCompletion.suggest("1381234", listOf("张三" to "138 1234 5678")),
        )
    }

    @Test
    fun longerNumberWinsWhenOneNoteIsAPrefixOfAnother() {
        // 同一号码被存成 10 位与 11 位两种写法：只留更长的那个。
        val pairs = listOf("短" to "1381234567", "长" to "13812345678")
        assertEquals(listOf("13812345678"), PhoneCompletion.suggest("1381234", pairs))
    }

    @Test
    fun moreThanMaxHitsAreTruncatedInContactOrder() {
        // 四条都命中且等长：截到 max 条，等长时保持通讯录顺序。
        val many = listOf(
            "a" to "13812345001",
            "b" to "13812345002",
            "c" to "13812345003",
            "d" to "13812345004",
        )
        assertEquals(
            listOf("13812345001", "13812345002", "13812345003"),
            PhoneCompletion.suggest("1381234500", many, max = 3),
        )
        assertTrue(PhoneCompletion.suggest("1381234500", many, max = 0).isEmpty())
    }

    @Test
    fun fewerThanSevenDigitsGivesNothing() {
        assertTrue(PhoneCompletion.suggest("138123", contacts).isEmpty())
        assertTrue(PhoneCompletion.suggest("", contacts).isEmpty())
        // 七位是门槛，够七位且命中就给。
        assertEquals(1, PhoneCompletion.suggest("1381234", contacts).size)
    }

    @Test
    fun nonDigitInputGivesNothing() {
        assertTrue(PhoneCompletion.suggest("138-1234", contacts).isEmpty())
        assertTrue(PhoneCompletion.suggest("1381234 ", contacts).isEmpty())
        assertTrue(PhoneCompletion.suggest("1381234a", contacts).isEmpty())
        assertTrue(PhoneCompletion.suggest("一三八一二三四", contacts).isEmpty())
    }

    @Test
    fun fullyTypedNumberIsReturnedToo() {
        assertEquals(listOf("13812345678"), PhoneCompletion.suggest("13812345678", contacts))
        // 打全了但通讯录里更长（同前缀）时，完全相等的那条仍排第一。
        val pairs = listOf("长" to "138123456789", "准" to "13812345678")
        assertEquals(listOf("13812345678", "138123456789"), PhoneCompletion.suggest("13812345678", pairs))
    }
}
