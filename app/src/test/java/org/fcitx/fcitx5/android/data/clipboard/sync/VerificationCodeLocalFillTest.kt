// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationCodeLocalFillTest {
    @Test fun onlyExplicitUnambiguousVerificationLabelsProduceFillCode() {
        assertEquals("012345", VerificationCode.extractForLocalFill("验证码：012345，请勿泄露"))
        assertEquals("1234", VerificationCode.extractForLocalFill("1234 是您的驗證碼"))
        assertEquals("987654", VerificationCode.extractForLocalFill("Verification code: 987654"))
        assertEquals("4321", VerificationCode.extractForLocalFill("Your OTP: 4321"))
        assertEquals("654321", VerificationCode.extractForLocalFill("one-time password: 654321"))
    }

    @Test fun bareNumbersAndAmbiguousMessagesHaveNoFillAction() {
        assertNull(VerificationCode.extractForLocalFill("123456"))
        assertNull(VerificationCode.extractForLocalFill("13800138000"))
        assertNull(VerificationCode.extractForLocalFill("order code: 123456"))
        assertNull(VerificationCode.extractForLocalFill("验证码 1234；验证码 5678"))
        assertNull(VerificationCode.extractForLocalFill("验证码 123456789"))
        assertNull(VerificationCode.extractForLocalFill("x".repeat(4097)))
        // Existing send parsing intentionally keeps its separate bare-number behaviour.
        assertEquals("123456", VerificationCode.extract("123456"))
    }
}
