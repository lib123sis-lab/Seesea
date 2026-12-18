// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MixedProductTest {
    @Test fun wholeProductAcrossLayouts() {
        for ((code, expected) in mapOf("wozaiyongiphone" to "我在用iPhone", "dakaigithub" to "打开GitHub",
            "wozhengzaishiyongiphone" to "我正在使用iPhone", "jintiangengxinleandroid" to "今天更新了Android",
            "dakaiwifi" to "打开Wi-Fi", "wodemacbook" to "我的MacBook")) {
            assertEquals(expected, EnglishNames.mixed(code))
            assertEquals(expected, EnglishNames.mixed(NineKeyCandidateRules.encodeDigits(code)))
        }
    }
    @Test fun exactSingleDoesNotHideAlternateSplitUnlessSelected() {
        val chars = listOf("线", "先", "县", "现")
        val mixed = listOf("西安", "县")
        assertEquals(listOf("线", "先", "西安", "县", "现"),
            NineKeyExactReading.withAlternate(NineKeyExactReading.prioritize(chars, mixed, false), "西安"))
        assertEquals(chars, NineKeyExactReading.prioritize(chars, mixed, true))
    }
    @Test fun literalCodesAreNotPrefixes() {
        for (code in listOf("wozaiyongipho", "wozaiyongai", "dakaigithubcom", "iphone", "wozaiyongiphone2"))
            assertNull(EnglishNames.mixed(code))
    }
}
