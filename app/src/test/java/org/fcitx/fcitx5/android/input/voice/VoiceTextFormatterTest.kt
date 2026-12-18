// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTextFormatterTest {
    @Test fun pauseMarksRequireFinishedSegments() {
        assertEquals("？", VoiceTextFormatter.pauseAfter("你到了吗", "我到门口了"))
        assertEquals("，", VoiceTextFormatter.pauseAfter("我们到了", "现在出发"))
        assertEquals("", VoiceTextFormatter.pauseAfter("我想去", "杭州"))
        assertEquals("", VoiceTextFormatter.pauseAfter("你到了吗", "问号"))
        assertEquals("", VoiceTextFormatter.pauseAfter("我们到了。", "明天再见"))
    }


    @Test
    fun numericScriptBoundariesCannotCreateANewNumber() {
        assertEquals("距离1三点五公里", VoiceTextFormatter.appendFinal("cn", "", "距 离 1三 点 五 公 里"))
        assertEquals("距离13.5公里", VoiceTextFormatter.appendFinal("cn", "", "距 离 13.5 公 里"))
        assertEquals("距离1 3.5公里", VoiceTextFormatter.appendFinal("cn", "", "距 离 1 三 点 五 公 里"))
        assertEquals("距离1 3.5公里", VoiceTextFormatter.appendFinal("cn", "", "距 离 1\u00a0三 点 五 公 里"))
        assertEquals("距离1 3.5公里", VoiceTextFormatter.appendFinal("cn", "", "距 离 1\u3000三 点 五 公 里"))
        assertEquals("距离1,3.5公里", VoiceTextFormatter.appendFinal("cn", "", "距 离 1，三 点 五 公 里"))
        assertEquals("12点半", VoiceTextFormatter.appendFinal("cn", "", "12 点 半"))
        assertEquals("24小时", VoiceTextFormatter.appendFinal("cn", "", "24 小 时"))
        assertEquals("2024年12月30日", VoiceTextFormatter.appendFinal("cn", "", "2024 年 十 二 月 三 十 日"))
        assertEquals("update3.5km", VoiceTextFormatter.appendFinal("cn", "", "update 三 点 五 km"))
    }

    @Test
    fun chineseSegmentsLoseTheirSpaces() {
        assertEquals("我们今天去吃饭", VoiceTextFormatter.normalized("cn", "我 们 今 天 去 吃 饭"))
    }

    @Test
    fun fullWidthAsciiIsNormalized() {
        assertEquals("我have一个Python脚本", VoiceTextFormatter.normalized("cn", "我ｈａｖｅ一个Ｐｙｔｈｏｎ脚本"))
    }

    @Test
    fun englishWordSpacingSurvives() {
        assertEquals("hello world你好", VoiceTextFormatter.normalized("cn", "hello world 你好"))
    }

    @Test
    fun invisibleMarksAreDropped() {
        assertEquals("你好", VoiceTextFormatter.normalized("cn", "你\u200B好\uFEFF"))
    }

    @Test
    fun appendFinalCompactsChinese() {
        assertEquals("今天天气不错", VoiceTextFormatter.appendFinal("cn", "", "今 天 天 气 不 错"))
        assertEquals("今天天气不错", VoiceTextFormatter.appendFinal("cn", "今天", "天 气 不 错"))
    }

    @Test
    fun finalChineseRecognitionNormalizesUnambiguousNumbers() {
        assertEquals("距离3.5公里", VoiceTextFormatter.appendFinal("cn", "距离", "三 点 五 公 里"))
        assertEquals("约一百五", VoiceTextFormatter.appendFinal("cn", "约", "一百五"))
    }

    @Test
    fun partialRecognitionWaitsForTheFinalSegment() {
        assertEquals("十五", VoiceTextFormatter.appendPartial("cn", "", "十 五"))
        assertEquals("十五 ", VoiceTextFormatter.appendFinal("en", "", "十五"))
    }

    @Test
    fun englishPathKeepsRawSpacing() {
        assertEquals("hello  world ", VoiceTextFormatter.normalized("en", "hello  world "))
    }
}
