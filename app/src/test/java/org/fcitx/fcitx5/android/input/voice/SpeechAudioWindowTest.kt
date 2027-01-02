// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class SpeechAudioWindowTest {
    @Test fun previewIsFinalizedOnlyOnce() {
        var calls = 0
        val window = SpeechAudioWindow { calls++; "你好" }
        assertFalse(window.append(ShortArray(32000) { 500 }, 32000))
        assertEquals("你好", window.preview)
        assertEquals("你好", window.finish())
        assertEquals("", window.finish())
        assertEquals(1, calls)
    }

    @Test fun backlogSkipsPreviewButKeepsSpeechAndTail() {
        val sizes = mutableListOf<Int>()
        val window = SpeechAudioWindow { sizes.add(it.size); "整句" }
        repeat(25) { window.append(ShortArray(1600) { 500 }, 1600, false) }
        assertEquals(emptyList<Int>(), sizes)
        assertEquals("整句", window.finish())
        assertEquals(listOf(40000), sizes)
    }

    @Test fun firstPreviewAfterEightPackets() {
        val window = SpeechAudioWindow { "预览" }
        repeat(7) { window.append(ShortArray(1600) { 500 }, 1600) }
        assertEquals("", window.preview)
        window.append(ShortArray(1600) { 500 }, 1600)
        assertEquals("预览", window.preview)
    }

    @Test fun pauseAndLimitKeepTheTail() {
        val window = SpeechAudioWindow { it.size.toString() }
        assertTrue(window.append(ShortArray(64000) { if (it < 56000) 500 else 0 }, 64000))
        assertEquals("64000", window.committed)
        assertFalse(window.append(ShortArray(200000) { 500 }, 200000, false))
        assertEquals("200000", window.finish())
        assertTrue(window.append(ShortArray(240000) { 500 }, 240000, false))
        assertEquals("192000", window.committed)
        assertEquals("48000", window.finish())
    }

    @Test fun longSpeechKeepsEverySampleOnceAndCutsAtPause() {
        val pcm = ShortArray(528123) { i ->
            if (i in 182400 until 185600) 0 else ((i % 9000) - 4500).toShort()
        }
        var read = 0
        var first = 0
        val window = SpeechAudioWindow { chunk ->
            if (read == 0) first = chunk.size
            for (value in chunk) assertEquals(pcm[read++].toInt(), (value * 32768).toInt())
            "词"
        }
        var offset = 0
        val result = StringBuilder()
        while (offset < pcm.size) {
            val n = minOf(1597, pcm.size - offset)
            if (window.append(pcm.copyOfRange(offset, offset + n), n, false)) result.append(window.committed)
            offset += n
        }
        result.append(window.finish())
        assertTrue(first in 183360..184640)
        assertEquals(pcm.size, read)
        assertEquals("词词词", result.toString())
        assertEquals("", window.finish())
    }

    @Test fun clearDropsLookaheadAndStalePreview() {
        val window = SpeechAudioWindow { it.size.toString() }
        window.append(ShortArray(16000) { 800 }, 16000)
        assertTrue(window.append(ShortArray(224000) { 800 }, 224000))
        assertEquals("", window.preview)
        window.clear()
        assertEquals("", window.finish())
        assertEquals("", window.committed)
        window.append(shortArrayOf(900), 1)
        assertEquals("1", window.finish())
    }

    @Test fun softSpeechAndBackgroundStayWithThePhrase() {
        val decoded = mutableListOf<Int>()
        val window = SpeechAudioWindow { decoded.add(it.size); "整句" }
        val pcm = ShortArray(16_000 * 7) { i ->
            when {
                i < 56_000 -> 1000
                i == 86_000 -> 180 // one isolated transient must not start a second utterance
                else -> if (i % 2 == 0) 35 else -35
            }
        }
        for (i in pcm.indices step 1600) {
            assertFalse(window.append(pcm.copyOfRange(i, i + 1600), 1600, false))
        }
        assertEquals("整句", window.finish())
        assertEquals(listOf(pcm.size), decoded)
    }

    @Test fun silenceAndCancellationDiscardAudio() {
        val window = SpeechAudioWindow { error("unexpected decode") }
        assertFalse(window.append(ShortArray(64000), 64000))
        window.append(shortArrayOf(-1000), 1)
        window.clear()
        assertEquals("", window.finish())
    }

    @Test fun previewContinuesPastTwelveSecondsWhenCaughtUp() {
        val window = SpeechAudioWindow { it.size.toString() }
        val packet = ShortArray(1600) { 700 }
        repeat(133) { window.append(packet, packet.size) }
        assertTrue(window.preview.toInt() > 12 * 16000)
        assertEquals("", window.committed)
        assertEquals("212800", window.finish())
    }

    @Test fun backlogDoesNotDecodeExtraLongPreviews() {
        val sizes = mutableListOf<Int>()
        val window = SpeechAudioWindow { sizes.add(it.size); "长句" }
        val packet = ShortArray(1600) { 800 }
        repeat(148) { window.append(packet, packet.size, it < 120) }
        assertTrue(sizes.all { it <= 192000 })
        assertEquals("长句", window.finish())
        assertEquals(236800, sizes.last())
    }

    @Test fun longDigitalPauseBetweenPacketsKeepsBothOnsets() {
        val chunks = mutableListOf<Int>()
        val w = SpeechAudioWindow { x -> chunks.add(x.size); "句" }
        val speech = 12 * 16000 + 317
        val pcm = ShortArray(speech + 3200 + 16000) { if (it in speech until speech + 3200) 0 else 900 }
        val text = StringBuilder()
        for (i in pcm.indices step 1600) {
            val packet = pcm.copyOfRange(i, minOf(i + 1600, pcm.size))
            if (w.append(packet, packet.size, false)) text.append(w.committed)
        }
        text.append(w.finish())
        assertEquals("句句", text.toString())
        assertEquals(listOf(speech + 1600, 17600), chunks)
        assertEquals(pcm.size, chunks.sum())
    }

    @Test fun shortPauseInAnOrdinarySentenceKeepsContext() {
        val w = SpeechAudioWindow { it.size.toString() }
        val pcm = ShortArray(104000) { if (it in 80000 until 83200) 0 else 500 }
        assertFalse(w.append(pcm, pcm.size, false))
        assertEquals(pcm.size.toString(), w.finish())
    }

    @Test fun trimOnlyLongNearSilenceWithADigitalGap() {
        fun decode(level: Short): Int {
            val w = SpeechAudioWindow { it.size.toString() }
            val pcm = ShortArray(40000) { i -> when {
                i < 20000 -> level
                i < 23200 -> 0
                else -> 600
            } }
            assertFalse(w.append(pcm, pcm.size, false))
            return w.finish().toInt()
        }
        assertEquals(17600, decode(12))
        assertEquals(40000, decode(35))
        assertEquals(40000, decode(-35))
    }

    @Test fun longUtteranceCanUseAnEarlierDigitalBreak() {
        var total = 0
        val w = SpeechAudioWindow { total += it.size; it.size.toString() }
        val pcm = ShortArray(200000) { if (it in 96000 until 99200) 0 else 900 }
        assertTrue(w.append(pcm, pcm.size, false))
        assertEquals("97600", w.committed)
        assertEquals("102400", w.finish())
        assertEquals(pcm.size, total)
    }
}
