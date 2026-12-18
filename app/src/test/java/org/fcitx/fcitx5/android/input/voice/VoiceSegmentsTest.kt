// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSegmentsTest {
    @Test fun onlyConsiderThisRecordingAndSkipEmptyEndpoints() {
        val segments = VoiceSegments(2)
        val first = segments.append("cn", "原文", "今天") { error("previous recording") }
        assertEquals("原文今天", first)
        assertEquals(first, segments.append("cn", first, " ") { error("empty segment") })
        assertEquals("原文今天明天", segments.append("cn", first, "明天") { false })
    }

    @Test fun englishKeepsWordBoundaries() {
        assertEquals("one two ", VoiceSegments(0).append("en", "one ", "two") { error("English") })
    }
}
