package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.input.keyboard.EnglishLatinWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real production text transformation, not a visual-only text spacing adjustment. */
class EnglishLatinWidthTest {
    @Test fun continuousWordsAreTightAscii() {
        assertEquals("codex", EnglishLatinWidth.normalize("ｃｏｄｅｘ"))
        assertEquals("work", EnglishLatinWidth.normalize("ｗｏｒｋ"))
        assertEquals("Codex2026", EnglishLatinWidth.normalize("Ｃｏｄｅｘ２０２６"))
        assertEquals(5, EnglishLatinWidth.normalize("ｗｏｒｋ!").length)
    }

    @Test fun spacesAreOnlyAtRealWordBoundaries() {
        assertEquals("hello world", EnglishLatinWidth.normalize("ｈｅｌｌｏ　ｗｏｒｌｄ"))
        assertEquals("hello world", EnglishLatinWidth.normalize("hello world"))
        assertEquals("c o d e x", EnglishLatinWidth.normalize("ｃ ｏ ｄ ｅ ｘ"))
        assertEquals("work test", EnglishLatinWidth.normalize("work test"))
    }

    @Test fun preservesMixedChineseAndSymbolsWhileFoldingEnglishAscii() {
        assertEquals("中文codex测试", EnglishLatinWidth.normalize("中文ｃｏｄｅｘ测试"))
        assertEquals("hello, world!", EnglishLatinWidth.normalize("ｈｅｌｌｏ，　ｗｏｒｌｄ！"))
        assertEquals("😊abc文", EnglishLatinWidth.normalize("😊ａｂｃ文"))
    }

    @Test fun normalizedCandidateAndPreeditKeepCursorAndFormatting() {
        val raw = FormattedText(arrayOf("ｃｏ", "ｄｅｘ"), intArrayOf(8, 8), 3)
        val normalized = EnglishLatinWidth.normalize(raw)
        assertEquals("codex", normalized.toString())
        assertEquals(3, normalized.cursor)
        assertTrue(normalized.flags.contentEquals(raw.flags))
        assertEquals(raw.length, normalized.length)
        assertSame(normalized, EnglishLatinWidth.normalize(normalized))
    }

    @Test fun ordinaryAsciiAndIntentionalSpacesAreNeverRewritten() {
        val ascii = "hello world"
        assertSame(ascii, EnglishLatinWidth.normalize(ascii))
        val deliberate = "c  o   d"
        assertEquals(deliberate, EnglishLatinWidth.normalize(deliberate))
    }
}
