// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import org.junit.Assert.*
import org.junit.Test

class VoicePrefixTest {
    @Test fun earlyPreviewOnlyOnChineseReturnLeg() {
        val source = "It is cold today."
        assertFalse(HyQuality.safePrefix(source, "今天有点"))
        assertTrue(HyQuality.safePrefix(source, "今天有点", returningVoice = true))
        for (value in listOf("今天", "今天有", "以下是翻译", "保留已经", "今天A股", "翻译结果", "只输出正文", "今天有点3")) {
            assertFalse(value, HyQuality.safePrefix(source, value, returningVoice = true))
        }
    }

    @Test fun factSensitiveAndInstructionalTextMustWait() {
        for (source in listOf("API review tomorrow.", "Order 473 is late.", "Tom")) {
            assertFalse(source, HyQuality.safePrefix(source, "今天有点", returningVoice = true))
        }
        assertFalse(HyQuality.safePrefix("Tomorrow morning.", "保留已经是目标语言的片段", returningVoice = true))
    }
}
