// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class EastAsianTest {
    private fun table(name: String) = CodeTable(File("src/main/assets/keyboards/$name.bin").inputStream())

    @Test fun koreanResegmentsAfterDelete() {
        for ((keys,text) in mapOf("ㅎㅏㄴㄱㅡㄹ" to "한글", "ㅇㅏㄴㄴㅕㅇ" to "안녕",
            "ㄱㅗㅏ" to "과", "ㄷㅏㄹㄱ" to "닭", "ㄷㅏㄹㄱㅣ" to "달기", "ㅃㅏㅇ" to "빵",
            "ㅅㅓㅇㅜㄹ" to "서울", "ㅎㅏㄴㄱㅡ" to "한그")) {
            assertEquals(text, EastAsianText.korean(keys))
        }
    }

    @Test fun compoundFinalsSplitAndRejoinOneComponentAtATime() {
        for (keys in listOf("ㄷㅏㄺㅣ", "ㄷㅏㄹㄱㅣ")) {
            var raw = keys
            for (text in listOf("달기", "닭", "달", "다", "ㄷ", "")) {
                assertEquals(text, EastAsianText.korean(raw))
                raw = EastAsianText.koreanBackspace(raw)
            }
        }
        assertEquals("ㅘ", EastAsianText.korean("ㅗㅏ"))
        assertEquals("고", EastAsianText.korean(EastAsianText.koreanBackspace("ㄱㅘ")))
    }

    @Test fun exactCodesKeepTheirWeightOrderBeforeNearbyCompletions() {
        for ((name, code) in listOf("wubi" to "wq", "stroke" to "szhs")) {
            val index = table(name)
            val exact = index.lookup(code, false)
            assertTrue(exact.isNotEmpty())
            val all = index.lookup(code)
            assertEquals(exact, all.take(exact.size))
            assertEquals(all.distinct(), all)
            val next = (if (name == "wubi") "abcdefghijklmnopqrstuvwxyz" else "hspnz")
                .flatMap { index.lookup(code + it, false) }.filterNot { it in exact }.distinct()
            assertTrue(next.isNotEmpty())
            assertTrue(all[exact.size] in next)
        }
    }

    @Test fun romaji() {
        for ((keys,text) in mapOf("konnichiwa" to "こんにちわ", "nihon" to "にほん",
            "nihongo" to "にほんご", "gakkou" to "がっこう", "tokyo" to "ときょ",
            "toukyou" to "とうきょう", "shin'you" to "しんよう", "shinjuku" to "しんじゅく")) {
            assertEquals(text, EastAsianText.japanese(keys))
        }
        assertEquals("カタカナ", EastAsianText.katakana("かたかな"))
    }

    @Test fun wubi86() {
        val wubi = table("wubi")
        assertEquals("我", wubi.lookup("q").first())
        assertTrue("你" in wubi.lookup("wqiy"))
        assertTrue("你好" in wubi.lookup("wqvb"))
        assertTrue("中国" in wubi.lookup("khlg"))
    }

    @Test fun japaneseConversions() {
        val ja = table("ja")
        assertTrue("日本" in ja.japanese("にほん"))
        assertTrue("東京" in ja.japanese("とうきょう"))
        assertTrue("学校" in ja.japanese("がっこう"))
    }

    @Test fun strokes() {
        val stroke = table("stroke")
        assertTrue("中" in stroke.lookup("szhs"))
        assertEquals(listOf("中"), stroke.lookup("szhs", accept = { it == "中" }))
        assertTrue("你" in stroke.lookup("pspzspn"))
        assertTrue("好" in stroke.lookup("zphzsh"))
    }
}
