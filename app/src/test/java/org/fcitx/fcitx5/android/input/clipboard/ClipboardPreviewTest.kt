// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardPreviewTest {
    @Test fun allKindsOfTextRemainVisible() {
        for (text in listOf("001234", "１２３", "验证码 012345", "OTP: 123456", "pass1234", "带符号!@#", "•原文")) {
            assertEquals(text, ClipboardPreview.card(text))
            assertEquals(text, ClipboardPreview.menu(text))
        }
    }

    @Test fun previewsBoundLayoutWorkWithoutChangingTheOriginal() {
        val text = "a\nb\nc\nd\ne"
        assertEquals("a\nb\nc\nd", ClipboardPreview.card(text))
        assertEquals("a b c d e", ClipboardPreview.menu(text))
        assertEquals(128, ClipboardPreview.card("x".repeat(4096)).length)
        assertEquals(1024, ClipboardPreview.menu("x".repeat(4096)).length)
    }
}
