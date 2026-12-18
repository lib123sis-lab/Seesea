// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPhraseDefaultsTest {

    private val defaults = SystemPhraseDefaults.All

    @Test
    fun addsMissingAbbreviationsAndStaysIdempotent() {
        val once = SystemPhraseDefaults.inject("kbky,1=可不可以\n", defaults)
        assertTrue(once.contains("xs,2=\uD83E\uDD23"))
        assertTrue(once.contains("xk,2=\uD83D\uDE02"))
        assertTrue(once.contains("kbky,1=可不可以"))
        assertTrue(once.contains(SystemPhraseDefaults.BEGIN))
        assertEquals(once, SystemPhraseDefaults.inject(once, defaults))
    }

    @Test
    fun addsSymbolNamesBehindTheChineseWord() {
        val result = SystemPhraseDefaults.inject("kbky,1=可不可以\n", defaults)
        assertTrue(result.contains("jiahao,2=\u2795"))
        assertTrue(result.contains("jianhao,2=\u2796"))
        assertTrue(result.contains("chenghao,2=\u2716"))
        assertTrue(result.contains("chuhao,2=\u2797"))
        assertTrue(result.contains("baifenhao,2=\uFF05"))
        assertTrue(result.contains("denghao,2=\uFF1D"))
        assertFalse(result.contains("jiahao,1="))
    }

    @Test
    fun keepsUserOwnedKeyAndOnlyAddsMissingOne() {
        val existing = "xs,3=用户自己的表情\n"
        val result = SystemPhraseDefaults.inject(existing, defaults)
        assertTrue(result.contains("xs,3=用户自己的表情"))
        assertFalse(result.contains("\nxs,2="))
        assertTrue(result.contains("xk,2=\uD83D\uDE02"))
        assertEquals(listOf("xk", "jiahao", "jianhao", "chenghao", "chuhao", "baifenhao", "denghao",
                "jxs", "zsy", "yyds", "xswl", "awsl", "nsdd", "zqsg", "xdm", "jrm", "pyq",
                "yygq", "dddd", "tql", "dbq", "xjj", "srds", "drl", "hxd"),
            SystemPhraseDefaults.injectedKeys(existing, defaults))
    }

    @Test
    fun disabledUserPhraseStillReservesTheKey() {
        val existing = "xk,-2=停用的\n"
        val result = SystemPhraseDefaults.inject(existing, defaults)
        assertFalse(result.contains("xk,2="))
        assertTrue(result.contains("xs,2=\uD83E\uDD23"))
    }

    @Test
    fun userSymbolPhraseWinsOverTheSystemDefault() {
        val existing = "jiahao,7=用户自定义加号\n"
        val result = SystemPhraseDefaults.inject(existing, defaults)
        assertTrue(result.contains("jiahao,7=用户自定义加号"))
        assertFalse(result.contains("jiahao,2="))
    }

    @Test
    fun initialsKeepTheirExpectedFirstCandidate() {
        val result = SystemPhraseDefaults.inject("", defaults)
        assertTrue(result.contains("jxs,1=继续说"))
        assertTrue(result.contains("zsy,1=这样啊"))
    }

    @Test
    fun emptyFileGetsOnlyTheSystemBlock() {
        val result = SystemPhraseDefaults.inject("", defaults)
        assertTrue(result.startsWith(SystemPhraseDefaults.BEGIN))
        assertTrue(result.trimEnd().endsWith(SystemPhraseDefaults.END.trimEnd()))
    }

    @Test
    fun missingTrailingNewlineIsRepaired() {
        val result = SystemPhraseDefaults.inject("kbky,1=可不可以", defaults)
        assertTrue(result.startsWith("kbky,1=可不可以\n"))
        assertFalse(result.contains("可不可以# fcitx-system-defaults"))
    }

    @Test
    fun retuneMovesTheRetiredEmojiToItsNewSlot() {
        val existing = "# fcitx-system-defaults v046 begin\n" +
                "xs,1=\uD83E\uDD23\n" +
                "xk,1=\uD83D\uDE02\n" +
                "kbky,1=可不可以\n"
        val result = SystemPhraseDefaults.retune(existing, SystemPhraseDefaults.Retired, defaults)
        assertTrue(result.contains("xs,2=\uD83E\uDD23"))
        assertFalse(result.contains("xs,1=\uD83E\uDD23"))
        assertTrue(result.contains("xk,2=\uD83D\uDE02"))
        assertTrue(result.contains("kbky,1=可不可以"))
    }

    @Test
    fun retuneLeavesAUserChosenOrderAlone() {
        val existing = "xs,1=\uD83E\uDD23\n"
        val edited = existing.replace("xs,1=", "xs,3=")
        assertEquals(edited, SystemPhraseDefaults.retune(edited, SystemPhraseDefaults.Retired, defaults))
    }

    @Test
    fun retuneIsIdempotentAndPreservesTheNewlineShape() {
        val once = SystemPhraseDefaults.retune("xs,1=\uD83E\uDD23\nkbky,1=可不可以\n", SystemPhraseDefaults.Retired, defaults)
        assertEquals(once, SystemPhraseDefaults.retune(once, SystemPhraseDefaults.Retired, defaults))
        val withoutNewline = SystemPhraseDefaults.retune("xs,1=\uD83E\uDD23", SystemPhraseDefaults.Retired, defaults)
        assertEquals("xs,2=\uD83E\uDD23", withoutNewline)
    }
}
