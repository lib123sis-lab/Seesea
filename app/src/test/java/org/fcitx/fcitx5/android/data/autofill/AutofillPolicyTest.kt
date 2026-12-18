// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.data.autofill

import org.fcitx.fcitx5.android.data.autofill.AutofillPolicy.FieldKind
import org.fcitx.fcitx5.android.data.autofill.AutofillPolicy.FieldSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G8 的核心保证：密码/验证码/银行卡字段即使长得像电话或邮箱，也不会变成可填目标；
 * 单次最多三条；没有权限或没有可填字段时返回空表。
 */
class AutofillPolicyTest {

    private companion object {
        // android.text.InputType 的字面量，与策略层保持同一份语义。
        const val CLASS_TEXT = 0x00000001
        const val CLASS_NUMBER = 0x00000002
        const val CLASS_PHONE = 0x00000003
        const val TEXT_PASSWORD = CLASS_TEXT or 0x00000080
        const val NUMBER_PASSWORD = CLASS_NUMBER or 0x00000010
        const val TEXT_EMAIL = CLASS_TEXT or 0x00000020
        const val TEXT_PLAIN = CLASS_TEXT

        fun signal(hints: List<String>?, inputType: Int = TEXT_PLAIN, isText: Boolean = true) =
            FieldSignal(hints = hints, inputType = inputType, isTextField = isText)

        fun phoneHint() = signal(listOf("phoneNumber"))
        fun emailHint() = signal(listOf("emailAddress"))
    }

    // --- 过滤：不该填的字段永远进不了 targets -------------------------------

    @Test
    fun passwordHintIsBlocked() {
        assertEquals(FieldKind.BLOCKED, AutofillPolicy.classify(signal(listOf("password"))))
        assertTrue(AutofillPolicy.targets(listOf(signal(listOf("password")))).isEmpty())
    }

    @Test
    fun passwordInputTypeIsBlockedEvenWithoutHint() {
        assertEquals(FieldKind.BLOCKED, AutofillPolicy.classify(signal(null, TEXT_PASSWORD)))
        assertEquals(FieldKind.BLOCKED, AutofillPolicy.classify(signal(null, NUMBER_PASSWORD)))
    }

    @Test
    fun passwordWinsOverPhoneLookingField() {
        // hint 说 password，inputType 却是电话：拒绝优先。
        val disguised = signal(listOf("password"), CLASS_PHONE)
        assertEquals(FieldKind.BLOCKED, AutofillPolicy.classify(disguised))
        assertTrue(AutofillPolicy.targets(listOf(disguised)).isEmpty())
    }

    @Test
    fun verificationCodeIsBlocked() {
        assertEquals(FieldKind.BLOCKED, AutofillPolicy.classify(signal(listOf("smsOTPCode"))))
        assertEquals(FieldKind.BLOCKED, AutofillPolicy.classify(signal(listOf("one-time-code"))))
        assertEquals(FieldKind.BLOCKED, AutofillPolicy.classify(signal(listOf("verificationCode"))))
    }

    @Test
    fun creditCardFieldIsBlocked() {
        assertEquals(FieldKind.BLOCKED, AutofillPolicy.classify(signal(listOf("creditCardNumber"))))
        assertEquals(FieldKind.BLOCKED, AutofillPolicy.classify(signal(listOf("creditCardSecurityCode"))))
    }

    @Test
    fun nonTextFieldIsIgnored() {
        assertEquals(FieldKind.OTHER, AutofillPolicy.classify(signal(listOf("phoneNumber"), isText = false)))
        assertTrue(AutofillPolicy.targets(listOf(signal(listOf("phoneNumber"), isText = false))).isEmpty())
    }

    // --- 接受：只有电话与邮箱 ------------------------------------------------

    @Test
    fun phoneFieldIsAcceptedByHintOrInputType() {
        assertEquals(FieldKind.PHONE, AutofillPolicy.classify(phoneHint()))
        assertEquals(FieldKind.PHONE, AutofillPolicy.classify(signal(null, CLASS_PHONE)))
    }

    @Test
    fun emailFieldIsAcceptedByHintOrInputType() {
        assertEquals(FieldKind.EMAIL, AutofillPolicy.classify(emailHint()))
        assertEquals(FieldKind.EMAIL, AutofillPolicy.classify(signal(null, TEXT_EMAIL)))
    }

    @Test
    fun mixedFormKeepsOnlyPhoneAndEmailTargets() {
        val signals = listOf(
            signal(listOf("name")),                 // 0 OTHER
            phoneHint(),                            // 1 PHONE
            signal(listOf("password")),             // 2 BLOCKED
            emailHint(),                            // 3 EMAIL
            signal(listOf("smsOTPCode")),           // 4 BLOCKED
            signal(listOf("creditCardNumber")),     // 5 BLOCKED
        )
        val targets = AutofillPolicy.targets(signals)
        assertEquals(listOf(1, 3), targets.map { it.nodeIndex })
        assertEquals(listOf(FieldKind.PHONE, FieldKind.EMAIL), targets.map { it.kind })
        // 服务层只遍历 targets，所以 2/4/5 三个字段不可能拿到任何值。
        assertFalse(targets.any { it.nodeIndex == 2 || it.nodeIndex == 4 || it.nodeIndex == 5 })
    }

    // --- 数据集：配对、截断、去重、权限 --------------------------------------

    @Test
    fun phoneAndEmailArePairedBySameOrdinal() {
        val targets = listOf(
            AutofillPolicy.Target(0, FieldKind.PHONE),
            AutofillPolicy.Target(1, FieldKind.EMAIL),
        )
        val offers = AutofillPolicy.offers(
            targets,
            phones = listOf("13800138000", "13900139000"),
            emails = listOf("a@example.com", "b@example.com"),
            hasPermission = true,
        )
        assertEquals(2, offers.size)
        assertEquals("13800138000", offers[0].phone)
        assertEquals("a@example.com", offers[0].email)
        assertEquals("13900139000", offers[1].phone)
        assertEquals("b@example.com", offers[1].email)
    }

    @Test
    fun onlyPhoneRequestIgnoresEmails() {
        val targets = listOf(AutofillPolicy.Target(0, FieldKind.PHONE))
        val offers = AutofillPolicy.offers(
            targets,
            phones = listOf("13800138000"),
            emails = listOf("a@example.com"),
            hasPermission = true,
        )
        assertEquals(1, offers.size)
        assertEquals("13800138000", offers.single().phone)
        assertNull(offers.single().email)
    }

    @Test
    fun onlyEmailRequestIgnoresPhones() {
        val targets = listOf(AutofillPolicy.Target(0, FieldKind.EMAIL))
        val offers = AutofillPolicy.offers(
            targets,
            phones = listOf("13800138000"),
            emails = listOf("a@example.com"),
            hasPermission = true,
        )
        assertEquals(1, offers.size)
        assertNull(offers.single().phone)
        assertEquals("a@example.com", offers.single().email)
    }

    @Test
    fun moreThanThreeValuesAreTruncated() {
        val targets = listOf(AutofillPolicy.Target(0, FieldKind.PHONE))
        val phones = (1..5).map { "1380013800$it" }
        val offers = AutofillPolicy.offers(targets, phones, emptyList(), hasPermission = true)
        assertEquals(AutofillPolicy.MAX_DATASETS, offers.size)
        assertEquals(3, offers.size)
    }

    @Test
    fun duplicateValuesAppearOnce() {
        val targets = listOf(AutofillPolicy.Target(0, FieldKind.PHONE))
        val offers = AutofillPolicy.offers(
            targets,
            phones = listOf("13800138000", "13800138000", " "),
            emails = emptyList(),
            hasPermission = true,
        )
        assertEquals(1, offers.size)
        assertEquals("13800138000", offers.single().phone)
    }

    @Test
    fun noPermissionReturnsEmptyWithoutValues() {
        val targets = listOf(AutofillPolicy.Target(0, FieldKind.PHONE))
        val offers = AutofillPolicy.offers(
            targets,
            phones = listOf("13800138000"),
            emails = listOf("a@example.com"),
            hasPermission = false,
        )
        assertTrue(offers.isEmpty())
    }

    @Test
    fun emptyRequestReturnsEmpty() {
        assertTrue(AutofillPolicy.targets(emptyList()).isEmpty())
        val offers = AutofillPolicy.offers(
            targets = emptyList(),
            phones = listOf("13800138000"),
            emails = listOf("a@example.com"),
            hasPermission = true,
        )
        assertTrue(offers.isEmpty())
    }

    @Test
    fun labelOnlyContainsOrdinal() {
        assertEquals("联系人 1", AutofillPolicy.labelFor(1))
        assertEquals("联系人 3", AutofillPolicy.labelFor(3))
        assertFalse(AutofillPolicy.labelFor(1).contains("13800138000"))
        assertFalse(AutofillPolicy.labelFor(1).contains("@"))
    }
}
