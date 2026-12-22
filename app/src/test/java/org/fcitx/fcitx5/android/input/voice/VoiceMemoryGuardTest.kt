// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class VoiceMemoryGuardTest {
    @Test fun ampleHeadroom() = assertTrue(VoiceMemoryGuard.allowPunctuation(false, 4096, 512))
    @Test fun lowRamDevice() = assertFalse(VoiceMemoryGuard.allowPunctuation(true, 4096, 512))
    @Test fun smallHeap() = assertFalse(VoiceMemoryGuard.allowPunctuation(false, 4096, 192))
    @Test fun unknownBudget() = assertFalse(VoiceMemoryGuard.allowPunctuation(false, 0, 512))
    @Test fun unknownHeap() = assertFalse(VoiceMemoryGuard.allowPunctuation(false, 4096, 0))
    @Test fun avoidQwenLoadPeak() = assertFalse(VoiceMemoryGuard.allowPunctuation(false, 2048, 512))
    @Test fun boundary() = assertTrue(VoiceMemoryGuard.allowPunctuation(false, 3072, 256))
}
