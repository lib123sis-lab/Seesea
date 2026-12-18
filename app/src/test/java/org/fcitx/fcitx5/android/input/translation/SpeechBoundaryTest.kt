// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.junit.Assert.*
import org.junit.Test

class SpeechBoundaryTest {
    @Test fun chunkBoundaries() {
        assertEquals(5, SpeechBoundary.end("我们到了。去看海吧", 0, 7))
        assertEquals(6, SpeechBoundary.end("hello world", 0, 8))
        assertEquals(3, SpeechBoundary.end("abc🌊def", 0, 4))
        assertEquals(8, SpeechBoundary.end("abc🌊def", 3, 8))
        assertEquals(6, SpeechBoundary.end("3.14159265", 0, 6))
    }
}
