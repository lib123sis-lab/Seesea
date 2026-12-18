// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HandwritingPinyinTest {
    private val table = HandwritingPinyin.parse(
        sequenceOf(
            "你\tnǐ",
            "好\thǎo",
            "bad-line",
            "xy\tduō",
            "空\t",
        )
    )

    @Test
    fun parseKeepsOnlyWellFormedEntries() {
        assertEquals(mapOf('你' to "nǐ", '好' to "hǎo"), table)
    }

    @Test
    fun readingsAreJoinedInSourceOrder() {
        assertEquals("nǐ hǎo", HandwritingPinyin.of("你好", table))
    }

    @Test
    fun missingReadingSuppressesTheAnnotation() {
        assertNull(HandwritingPinyin.of("你他", table))
    }

    @Test
    fun emptyTextHasNoAnnotation() {
        assertNull(HandwritingPinyin.of("", table))
    }

    @Test
    fun polyphonesCarryEveryCommonReading() {
        assertEquals(listOf("xíng", "háng"), HandwritingPinyin.readingsOf('行'))
        assertEquals(listOf("dé", "de", "děi"), HandwritingPinyin.readingsOf('得'))
        assertEquals(listOf("qiáng", "qiǎng", "jiàng"), HandwritingPinyin.readingsOf('强'))
    }

    @Test
    fun annotationShowsPolyphoneAlternatives() {
        val readings = mapOf('行' to "xíng", '走' to "zǒu")
        assertEquals(
            "xíng/háng zǒu",
            HandwritingPinyin.annotate("行走", readings, mapOf('行' to HandwritingPinyin.readingsOf('行'))),
        )
    }

    @Test
    fun annotationCanBeDrivenByAnInjectedTable() {
        assertEquals(
            "duō/zhuō nǐ",
            HandwritingPinyin.annotate("多你", table, mapOf('多' to listOf("duō", "zhuō"))),
        )
        assertEquals("nǐ hǎo", HandwritingPinyin.annotate("你好", table))
    }

    @Test
    fun annotationSuppressesMissingOrEmptyInput() {
        assertNull(HandwritingPinyin.annotate("你他", table))
        assertNull(HandwritingPinyin.annotate("", table))
    }
}
