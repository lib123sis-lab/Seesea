// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.preedit

import org.junit.Assert.*
import org.junit.Test

class PendingSpellingBurstTest {
    @Test fun deletingAnUnsentSuffixCanRestoreTheCurrentPanelWithoutAnotherNativeEvent() {
        val queue = org.fcitx.fcitx5.android.input.QueuedLetters<Char>()
        val editor = Any()
        for (raw in listOf("j", "wo qu", "yi qi sheng huo", "ni zai hang zhou ma")) {
            val code = raw.replace(" ", "")
            val run = queue.offer(1, editor, 0, 'x')!!
            assertTrue(queue.erase(1, editor, 0) { it == 'x' })
            assertFalse(queue.canDispatch(run))
            assertTrue(PendingSpelling.restoredPanel(code, raw, raw.length))
            assertFalse(PendingSpelling.restoredPanel(code, raw, 0))
            assertFalse(PendingSpelling.restoredPanel(code, raw.dropLast(1), -1))
            assertFalse(PendingSpelling.restoredPanel(code, raw + "x", -1))
            assertFalse(PendingSpelling.restoredPanel(code, "你$raw", -1))
            queue.finish(run)
        }
        assertFalse(PendingSpelling.restoredPanel("", "", -1))
    }

    @Test fun aBlankEngineAnnouncementOnlyUsesTheLiveFullPinyinKeyboard() {
        assertTrue(PendingSpelling.acceptsKeys("", true))
        assertFalse(PendingSpelling.acceptsKeys("", false))
        assertFalse(PendingSpelling.acceptsKeys("keyboard-us", true))
        assertTrue(PendingSpelling.acceptsKeys("pinyin", true))
        assertTrue(PendingSpelling.acceptsKeys("shuangpin", false))
    }

    @Test fun pressedWordKeepsItsReadingAcrossNativePrefixAndFullAcknowledgement() {
        val typed = "jinjinyouwei"
        assertEquals(typed, PendingSpelling.selectionCode(typed, false, "jin jin", 7))
        assertEquals(typed, PendingSpelling.selectionCode(typed, false, "jin jin you", 11))
        assertEquals(typed, PendingSpelling.selectionCode("", false, "jin jin you wei", 15))
    }

    @Test fun stalePanelDoesNotRestorePressedWordAfterAnEdit() {
        val typed = "jinjinyouwei"
        assertEquals("", PendingSpelling.selectionCode("", true, typed, typed.length))
        assertEquals("", PendingSpelling.selectionCode("", false, typed, 1))
        assertEquals("", PendingSpelling.selectionCode("", false, "津jin you wei", -1))
        assertEquals("", PendingSpelling.selectionCode("", false, null, -1))
        assertNotEquals(typed, PendingSpelling.selectionCode("jinjin", false, typed, -1))
        assertNotEquals(typed, PendingSpelling.selectionCode("", false, "jin jin you", -1))
    }

    @Test fun onlyShrinkingEchoesOfDeletedTextBuyMoreTime() {
        val progress = PendingSpelling.Progress()
        val old = "nizaihangzhouma"
        progress.reset(old.length)
        progress.onErase("", old, old.lastIndex)
        for (length in old.lastIndex downTo 0) {
            progress.onErase(old, old, length)
            val echo = old.take(length)
            assertTrue(progress.advanced(echo, old, "xingqu"))
            assertFalse(progress.advanced(echo, old, "xingqu"))
            assertFalse(progress.advanced(old.take(length + 1), old, "xingqu"))
        }
        assertTrue(progress.advanced("x", old, "xingqu"))
        assertFalse(progress.advanced("x", old, "xingqu"))
        assertFalse(progress.advanced("nizaihangzhou", old, "xingqu"))
        assertTrue(progress.advanced("xing", old, "xingqu"))
    }

    @Test fun oldAndNewMayShareAPrefixAcrossAnEmptyEcho() {
        val progress = PendingSpelling.Progress()
        progress.onErase("", "woqu", 0)
        assertTrue(progress.advanced("wo", "woqu", "women"))
        assertTrue(progress.advanced("", "woqu", "women"))
        assertTrue(progress.advanced("wo", "woqu", "women"))
        assertFalse(progress.advanced("w", "woqu", "women"))
        progress.reset()
        assertFalse(progress.advanced("wo", "", "ni"))
        assertTrue(progress.advanced("n", "", "ni"))
    }

    @Test fun finalDeleteDoesNotResurrectPrefixes() {
        val old = "jinjinyouwei"
        val target = "huyishi"
        for (n in 1..old.length) {
            assertTrue(PendingSpelling.awaitingDeletion(true, old.take(n), old))
            assertFalse(PendingSpelling.awaitingDeletion(false, old.take(n), old))
            assertTrue(PendingSpelling.behind(target, old.take(n), old))
        }
        assertFalse(PendingSpelling.awaitingDeletion(true, "", old))
        assertFalse(PendingSpelling.awaitingDeletion(true, "abc", old))
        assertFalse(PendingSpelling.behind(target, target, old))
    }

    @Test fun onlySeedUnselectedAsciiAtEnd() {
        assertEquals("yiqishenghuo", PendingSpelling.seed("yi qi sheng huo", -1))
        assertEquals("wo", PendingSpelling.seed("wo", 2))
        assertNull(PendingSpelling.seed("wo", 1))
        assertNull(PendingSpelling.seed("我qu", -1))
        assertNull(PendingSpelling.seed("xi'an", -1))
        assertNull(PendingSpelling.seed("a".repeat(49), -1))
        assertNull(PendingSpelling.seed(null, -1))
    }
}
