/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceNumberNormalizerTest {
    @Test fun calendarTimeAndMoneyAreContextual() {
        assertEquals("2026年1月5日下午3点05分，支付12.05元",
            VoiceNumberNormalizer.normalize("二零二六年一月五日下午三点零五分，支付十二元零五分"))
        assertEquals("8点半，25.60元", VoiceNumberNormalizer.normalize("八点半，二十五元六角"))
        assertEquals("2024年2月29日", VoiceNumberNormalizer.normalize("二〇二四年二月二十九日"))
        assertEquals("3.05元", VoiceNumberNormalizer.normalize("三点零五元"))
        assertEquals("10点30分见", VoiceNumberNormalizer.normalize("十点三十分见"))
        assertEquals("今天一点也不急，一元化，三点一四", VoiceNumberNormalizer.normalize("今天一点也不急，一元化，三点一四"))
        assertEquals("8.5分钟", VoiceNumberNormalizer.normalize("八点五分钟"))
    }


    @Test
    fun adjacentArabicAndChineseNumeralsAreNotFusedIntoANewNumber() {
        assertEquals("距离1三点五公里", VoiceNumberNormalizer.normalize("距离1三点五公里"))
        assertEquals("三点五2公里", VoiceNumberNormalizer.normalize("三点五2公里"))
        assertEquals("12点半", VoiceNumberNormalizer.normalize("12点半"))
        assertEquals("24小时", VoiceNumberNormalizer.normalize("24小时"))
        assertEquals("2024年12月30日", VoiceNumberNormalizer.normalize("2024年十二月三十日"))
        assertEquals("1，3.5公里", VoiceNumberNormalizer.normalize("1，三点五公里"))
    }

    @Test
    fun writesIntegers() {
        assertEquals("123", VoiceNumberNormalizer.normalize("一百二十三"))
        assertEquals("9999", VoiceNumberNormalizer.normalize("九千九百九十九"))
    }

    @Test
    fun writesTeenNumbers() {
        assertEquals("15个", VoiceNumberNormalizer.normalize("十五个"))
        assertEquals("18", VoiceNumberNormalizer.normalize("十八"))
    }

    @Test
    fun writesTwentySomething() {
        assertEquals("26个", VoiceNumberNormalizer.normalize("二十六个"))
        assertEquals("36", VoiceNumberNormalizer.normalize("三十六"))
    }

    @Test
    fun writesHundreds() {
        assertEquals("120", VoiceNumberNormalizer.normalize("一百二十"))
        assertEquals("200", VoiceNumberNormalizer.normalize("两百"))
        assertEquals("205", VoiceNumberNormalizer.normalize("二百零五"))
    }

    @Test
    fun writesThousands() {
        assertEquals("3500", VoiceNumberNormalizer.normalize("三千五百"))
        assertEquals("10001", VoiceNumberNormalizer.normalize("一万零一"))
    }

    @Test
    fun writesOneDecimalPlace() {
        assertEquals("3.5公里", VoiceNumberNormalizer.normalize("三点五公里"))
        assertEquals("0.5", VoiceNumberNormalizer.normalize("零点五"))
        assertEquals("99999.9", VoiceNumberNormalizer.normalize("九万九千九百九十九点九"))
    }

    @Test
    fun keepsAmbiguousFragmentsVerbatim() {
        // 「不猜」边界：口语省位、多小数位、越界、单字数字、逐位读数一律原样保留。
        assertEquals("一百五", VoiceNumberNormalizer.normalize("一百五"))
        assertEquals("两万五", VoiceNumberNormalizer.normalize("两万五"))
        assertEquals("三点一四", VoiceNumberNormalizer.normalize("三点一四"))
        assertEquals("十万", VoiceNumberNormalizer.normalize("十万"))
        assertEquals("十分", VoiceNumberNormalizer.normalize("十分"))
        assertEquals("二〇二五", VoiceNumberNormalizer.normalize("二〇二五"))
    }

    @Test
    fun keepsTextWithoutChineseNumeralsUnchanged() {
        assertEquals("今天天气不错", VoiceNumberNormalizer.normalize("今天天气不错"))
        assertEquals("hello 2024", VoiceNumberNormalizer.normalize("hello 2024"))
    }
}
