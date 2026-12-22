// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class VoiceQualityRecoveryTest {
    @Test fun protectedSpansNeverDisappear() {
        for ((raw, edited) in listOf(
            "我没有说他不能来" to "我说他不能来", "明天不一定不下雨" to "明天不一定下雨",
            "零下十二度" to "十二度", "3.5公里" to "35公里", "明天上午九点" to "今天上午九点",
            "发送到 me@example.com" to "发送到 me@example.cn", "金额-52元" to "金额52元",
            "版本0.74" to "版本0.75", "先用 Qwen" to "先用别的"
        )) assertEquals(raw, VoiceMeaning.safe(raw, edited))
    }

    @Test fun shortNamesNeedReviewedAliases() {
        assertTrue(VoiceMeaning.nearTerm("飞拉答", "飞拉达"))
        assertTrue(VoiceMeaning.nearTerm("沃集仙", "沃集鲜"))
        assertFalse(VoiceMeaning.nearTerm("我集鲜", "沃集鲜"))
        assertFalse(VoiceMeaning.nearTerm("查理九世", "查理九世"))
        assertFalse(VoiceMeaning.nearTerm("查理九世", "查里久世"))
    }

    @Test fun safePunctuationAndSpellingAreKept() {
        assertEquals("Seesea。", VoiceMeaning.safe("see sea", "Seesea。"))
        assertEquals("三点五公里。", VoiceMeaning.safe("三点五公里", "三点五公里。"))
        assertEquals("请记录距离。", VoiceMeaning.safe("请记录距离", "请记录距离。"))
    }

    @Test fun chineseEntriesDoNotCrowdOutLatinNames() {
        assertEquals(listOf("Seesea","Qwen","GitHub","Android"),
            VoiceMeaning.hotwords(List(500) { "中文" } + listOf("Android","github")))
    }
}
