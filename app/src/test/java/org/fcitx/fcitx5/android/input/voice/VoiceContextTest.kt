// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceContextTest {
    private fun final(text: String, hotwords: List<String> = emptyList(), lang: String = "cn") =
        VoiceFinalText.punctuate(null, lang, text, hotwords)

    @Test fun venueAndDurationAreEvidenceEvenWithNumbers() {
        assertEquals("博物馆的开放时间是9点到17点。", final("博物馆的开饭时间是9点到17点。"))
        assertEquals("开放时间早上9点至下午5点。", final("开饭时间早上9点至下午5点。"))
        assertEquals("图书馆几点开放？", final("图书馆几点开饭？"))
    }

    @Test fun mealOrIsolatedWordKeepsOriginal() {
        for (s in listOf("食堂开饭时间是9点到17点。", "博物馆的餐厅几点开饭？", "开饭时间到了。", "明天几点开饭？",
            "他说：“开饭时间到了。”", "开放时间请看公告。")) assertEquals(s, final(s))
        assertEquals("图书馆几点开饭？", final("图书馆几点开饭？", listOf("开饭")))
    }

    @Test fun correctsLocalContextOnly() {
        assertEquals("会议时间改到明天。", final("回忆时间改到明天。"))
        assertEquals("请登录网站。", final("请登陆网站。"))
        assertEquals("请在这里签名。", final("请再这里签名。"))
        assertEquals("我还想再听一次。", final("我还想在听一次。"))
        assertEquals("那段回忆很珍贵。", final("那段回忆很珍贵。"))
        assertEquals("大家都在听音乐。", final("大家都在听音乐。"))
    }
}
