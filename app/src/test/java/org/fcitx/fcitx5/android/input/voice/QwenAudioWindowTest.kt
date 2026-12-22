// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class QwenAudioWindowTest {
    @Test fun previewIsFinalizedOnlyOnce() {
        var calls = 0
        val window = QwenAudioWindow { calls++; "你好" }
        assertFalse(window.append(ShortArray(32000) { 500 }, 32000))
        assertEquals("你好", window.preview)
        assertEquals("你好", window.finish())
        assertEquals("", window.finish())
        assertEquals(1, calls)
    }

    @Test fun backlogSkipsPreviewButKeepsSpeechAndTail() {
        val sizes = mutableListOf<Int>()
        val window = QwenAudioWindow { sizes.add(it.size); "整句" }
        repeat(25) { window.append(ShortArray(1600) { 500 }, 1600, false) }
        assertEquals(emptyList<Int>(), sizes)
        assertEquals("整句", window.finish())
        assertEquals(listOf(40000), sizes)
    }

    @Test fun firstPreviewAfterEightPackets() {
        val window = QwenAudioWindow { "预览" }
        repeat(7) { window.append(ShortArray(1600) { 500 }, 1600) }
        assertEquals("", window.preview)
        window.append(ShortArray(1600) { 500 }, 1600)
        assertEquals("预览", window.preview)
    }

    @Test fun pauseAndLimitKeepTheTail() {
        val window = QwenAudioWindow { it.size.toString() }
        assertTrue(window.append(ShortArray(64000) { if (it < 56000) 500 else 0 }, 64000))
        assertEquals("64000", window.committed)
        assertTrue(window.append(ShortArray(200000) { 500 }, 200000))
        assertEquals("192000", window.committed)
        assertEquals("8000", window.finish())
    }

    @Test fun silenceAndCancellationDiscardAudio() {
        val window = QwenAudioWindow { error("unexpected decode") }
        assertFalse(window.append(ShortArray(64000), 64000))
        window.append(shortArrayOf(-1000), 1)
        window.clear()
        assertEquals("", window.finish())
    }
}
