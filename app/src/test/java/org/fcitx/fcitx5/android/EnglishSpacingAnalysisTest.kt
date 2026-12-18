package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.ui.main.settings.EnglishSpacingAnalysis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishSpacingAnalysisTest {
    private val classify = EnglishSpacingAnalysis::inspect

    @Test fun realInterLetterSpacesMustNotBeMistakenForFontSpacing() {
        val result = classify("c o d e x")
        assertEquals(EnglishSpacingAnalysis.Problem.REAL_EXTRA_SPACES, result.problem)
        assertTrue(result.codePoints.contains("U+0020"))
        assertEquals(9, result.length)
        assertEquals(EnglishSpacingAnalysis.Problem.REAL_EXTRA_SPACES, classify("w o r k").problem)
    }

    @Test fun fullwidthLettersAndIdeographicSpacesAreDifferent() {
        val result = classify("ｃｏｄｅｘ")
        assertEquals(EnglishSpacingAnalysis.Problem.FULLWIDTH_ASCII, result.problem)
        assertTrue(result.codePoints.startsWith("U+FF43"))
        assertEquals(EnglishSpacingAnalysis.Problem.FULLWIDTH_ASCII, classify("ｈｅｌｌｏ　ｗｏｒｌｄ").problem)
    }

    @Test fun normalAsciiAndWordBoundaryRemainValid() {
        for (value in listOf("codex", "work", "hello world")) {
            assertEquals(EnglishSpacingAnalysis.Problem.NORMAL_ASCII, classify(value).problem)
        }
        assertEquals("U+0063 U+006F U+0064 U+0065 U+0078", classify("codex").codePoints)
        assertEquals(EnglishSpacingAnalysis.Problem.EMPTY, classify("").problem)
        assertEquals(EnglishSpacingAnalysis.Problem.OTHER, classify("中文codex测试").problem)
        assertEquals(2, classify("a😊").length)
    }
}
