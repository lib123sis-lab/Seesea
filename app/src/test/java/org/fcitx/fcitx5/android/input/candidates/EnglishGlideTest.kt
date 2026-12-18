// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnglishGlideTest {
    private val keys = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").flatMapIndexed { row, letters ->
        letters.mapIndexed { index, letter ->
            SwipeDecoder.Key(letter, 100f * index + 50f * row, 70f * row, 50f, 35f)
        }
    }

    private fun trace(word: String): List<Pair<Float, Float>> {
        val vertices = word.map { letter -> keys.first { it.letter == letter } }
        return vertices.zipWithNext().flatMap { (a, b) ->
            (0 until 10).map { i ->
                a.cx + (b.cx-a.cx)*i/10f + 5f to a.cy + (b.cy-a.cy)*i/10f - 6f
            }
        } + listOf(vertices.last().cx to vertices.last().cy)
    }

    @Test fun curvesIgnoreInterveningKeysAndRepeatedLetters() {
        val words = listOf("hello", "hero", "halo", "how", "world", "wind", "wood")
        for (word in listOf("hello", "world")) {
            assertEquals(word, EnglishGlide.decode(trace(word), keys, words))
        }
    }

    @Test fun rejectsVerticalTapsWrongEndsAndIdenticalShapes() {
        assertNull(EnglishGlide.decode(trace("qaz"), keys, listOf("qaz")))
        assertNull(EnglishGlide.decode(trace("eee"), keys, listOf("eee")))
        assertNull(EnglishGlide.decode(trace("hello"), keys, listOf("help")))
        assertNull(EnglishGlide.decode(trace("hello"), keys, listOf("helo", "hello")))
    }
}
