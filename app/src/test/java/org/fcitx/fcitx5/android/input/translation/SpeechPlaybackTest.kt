// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechPlaybackTest {
    @Test fun recoverEvenWhenTheEngineLosesACallback() {
        assertEquals(SpeechPlayback.Action.FAILED, SpeechPlayback.action(false, false, false, false))
        assertEquals(SpeechPlayback.Action.WAIT, SpeechPlayback.action(false, true, false, false))
        assertEquals(SpeechPlayback.Action.WAIT, SpeechPlayback.action(true, false, false, false))
        assertEquals(SpeechPlayback.Action.COMPLETE, SpeechPlayback.action(true, false, false, true))
        assertEquals(SpeechPlayback.Action.WAIT, SpeechPlayback.action(true, true, false, true))
        assertEquals(SpeechPlayback.Action.FAILED, SpeechPlayback.action(true, true, true, false))
    }

    @Test fun longTextGetsOneBudgetPerChunk() {
        assertEquals(68_100L, SpeechPlayback.deadline(100L, 4, 100))
        assertEquals(260_100L, SpeechPlayback.deadline(100L, 999, 100))
        assertEquals(275_100L, SpeechPlayback.deadline(15_100L, 999, 100))
    }
}
