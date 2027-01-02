// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import org.junit.Assert.*
import org.junit.Test

class HyDocumentTest {
    @Test fun distinctiveTargetScriptsRequireLettersAndRejectMixedScripts() {
        for ((tag, sample) in mapOf(
            "ko" to "한글", "th" to "ไทย", "he" to "עברית", "ta" to "தமிழ்",
            "te" to "తెలుగు", "bo" to "བོད", "km" to "ខ្មែរ", "my" to "မြန်မာ",
            "gu" to "ગુજરાતી", "bn" to "বাংলা"
        )) {
            assertTrue(tag, HyDocument.alreadyTarget("$sample 123!", tag))
            assertFalse(tag, HyDocument.alreadyTarget("$sample A", tag))
            assertFalse(tag, HyDocument.alreadyTarget("123!", tag))
        }
    }

    @Test fun longParagraphsKeepCompleteSentencesAndHardSplitsAreSpacedInEnglish() {
        val raw = "你好。很高兴见到你。".repeat(50) + "\r\n" + "下次见！".repeat(50)
        val parts = HyDocument.parts(raw, 0)
        assertEquals(raw, parts.joinToString("") { it.text })
        assertTrue(parts.any { it.literal && it.text == "\r\n" })
        assertTrue(parts.filterNot { it.literal }.all { it.text.length <= 180 && it.text.last() in "。！" })
        assertTrue(parts.size < 10)
        assertEquals(" ", HyDocument.separator(parts[0], parts[1], "en", '.'))
        assertEquals("", HyDocument.separator(parts[0], parts[1], "zh", '。'))
        assertEquals("", HyDocument.separator(parts[0], HyDocument.Part("\n", true), "en", 'd'))
    }

    @Test fun preservePathsAndAdjacentProductIds() {
        val literals = listOf("""C:\Users\Alice\note.txt""", "/usr/lib/example.so", "X200", "HTTPS://example.org/a")
        val raw = "打开 " + literals[0] + " 和 " + literals[1] + "，型号" + literals[2] + "，见" + literals[3]
        val rows = HyDocument.parts(raw, 0)
        assertEquals(raw, rows.joinToString("") { it.text })
        assertTrue(rows.filter { it.literal }.map { it.text }.containsAll(literals))
    }

    @Test fun longJsonValuesDoNotOverflowTheRegexStack() {
        val input = "{\"text\":\"" + "a".repeat(11_900) + "\"}"
        val rows = HyDocument.parts(input, 0)
        assertEquals(input, rows.joinToString("") { it.text })
    }

    @Test fun originalDefaultsAndAllPairs() {
        assertEquals(listOf("zh","en","ja","fr","de","ru","ko"), HyPrompt.languages.take(7))
        assertEquals(42,HyPrompt.languages.distinct().size)
        assertEquals(HyPrompt.languages.indices.toList(), HyPrompt.editorOrder("zh"))
        for (a in -1..HyPrompt.languages.size) for (b in -1..HyPrompt.languages.size) {
            val active = listOf(4,8,19)
            val (x,y) = HyPrompt.direction(active,a,b)
            assertTrue((x != y || a == b && a in active) && x in active && y in active)
            if (a in active) assertEquals(a,x)
            if (b in active && b!=a) assertEquals(b,y)
        }
    }

    @Test fun longUnicodeAndLiterals() {
        val s = "长".repeat(179) + "🌍" + "词".repeat(4000) +
            "\n网址 https://seesea.example/app  订单 SE20261214 邮箱 test@abc.cn %s 12.35"
        val p = HyDocument.parts(s,0)
        assertEquals(s,p.joinToString("") { it.text })
        assertTrue(p.filterNot { it.literal }.all { it.text.length <= 180 && it.text.isNotBlank() })
        assertTrue(p.filter { it.literal }.map { it.text }.containsAll(listOf("SE20261214","https://seesea.example/app","%s","test@abc.cn","12.35")))
    }

    @Test fun structured() {
        val s = """{"name":"hello","nested":{"id":12,"title":"world"}}"""
        val p = HyDocument.parts(s,2)
        assertEquals(listOf("hello","world"), p.filterNot { it.literal }.map { it.text })
        assertEquals(s,p.joinToString("") { it.text })
        assertEquals("a\\\"b",p.first { !it.literal }.output("a\"b"))
        assertEquals("<p>HELLO</p>",HyDocument.parts("<p>hello</p>",2).joinToString("") { if(it.literal) it.text else it.text.uppercase() })
    }

    @Test fun customized() {
        assertNull(HyDocument.term("abc"))
        assertEquals("钱塘江" to "Qiantang",HyDocument.term("钱塘江 = Qiantang"))
        val p = HyPrompt.build(-1,1,"本句",emptyList(),4)
        assertTrue(p.contains("学术") && !p.contains("上文") && !p.contains("翻译风格："))
    }
}
