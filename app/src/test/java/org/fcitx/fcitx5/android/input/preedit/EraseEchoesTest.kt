// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.*
import org.junit.Test

class EraseEchoesTest {
    @Test fun twoPendingDeleteRunsMustNotReseedTheNextWord() {
        val echoes = PendingSpelling.EraseEchoes()
        echoes.replace("", "yiqishenghuo")
        echoes.replace("yiqishenghuo", "hewei")
        assertTrue(echoes.stale("yiqisheng", "baicubao"))
        assertFalse(echoes.stale("yiqi", "yiqi"))
        assertFalse(echoes.stale("yisheng", "baicubao"))
        assertFalse(echoes.stale("", "baicubao"))
        echoes.clear()
        assertFalse(echoes.stale("yiqi", "baicubao"))
    }

    @Test fun boundedWithinOneSpellingPreview() {
        val echoes = PendingSpelling.EraseEchoes()
        for (a in listOf("abc", "def", "ghi", "jkl")) echoes.replace(a, "next")
        assertFalse(echoes.stale("abc", "next"))
        assertTrue(echoes.stale("de", "next"))
        assertTrue(echoes.stale("jkl", "next"))
    }
}
