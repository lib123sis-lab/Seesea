/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSileroEndpointTest {

    private val chunk = 3_200

    @Test
    fun silenceWithoutSpeechIsNoSpeechAfterEightSeconds() {
        val endpoint = VoiceSileroEndpoint()
        var decision = VoiceEndpointDetector.Decision.CONTINUE
        repeat(40) { decision = endpoint.accept(chunk, false) }
        assertEquals(VoiceEndpointDetector.Decision.NO_SPEECH, decision)
    }

    @Test
    fun shortBlipNeverEndsTheUtteranceAsSilence() {
        val endpoint = VoiceSileroEndpoint()
        val blip = endpoint.accept(chunk, true) // 200 ms, below the 300 ms threshold
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, blip)
        var decision = VoiceEndpointDetector.Decision.CONTINUE
        // Plenty of silence: the blip never marks heardSpeech, so the endpoint must not
        // report SILENCE; it reports NO_SPEECH once the 8 s search window is over.
        repeat(60) { decision = endpoint.accept(chunk, false) }
        assertEquals(VoiceEndpointDetector.Decision.NO_SPEECH, decision)
    }

    @Test
    fun utteranceEndsOnceTheHangoverElapses() {
        val endpoint = VoiceSileroEndpoint()
        repeat(25) { endpoint.accept(chunk, true) } // 5 s of speech
        var decision = VoiceEndpointDetector.Decision.CONTINUE
        repeat(3) { decision = endpoint.accept(chunk, false) } // 600 ms, inside the 700 ms hangover
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, decision)
        decision = endpoint.accept(chunk, false) // 800 ms, past the hangover
        assertEquals(VoiceEndpointDetector.Decision.SILENCE, decision)
    }

    @Test
    fun utteranceEndsAfterSevenHundredMillisecondsOfSilence() {
        // 100 ms chunks pin the 0.7 s hangover exactly: 0.6 s must still be inside the word
        // (silence inside a slow, accented word), 0.7 s is the endpoint.
        val endpoint = VoiceSileroEndpoint()
        val chunk100 = 1_600
        repeat(10) { endpoint.accept(chunk100, true) } // 1 s of speech
        var decision = VoiceEndpointDetector.Decision.CONTINUE
        repeat(6) { decision = endpoint.accept(chunk100, false) } // 600 ms
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, decision)
        decision = endpoint.accept(chunk100, false) // 700 ms
        assertEquals(VoiceEndpointDetector.Decision.SILENCE, decision)
    }

    @Test
    fun hardLimitStaysAtTwoMinutes() {
        val endpoint = VoiceSileroEndpoint()
        var decision = VoiceEndpointDetector.Decision.CONTINUE
        repeat(600) { decision = endpoint.accept(chunk, true) } // 120 s
        assertEquals(VoiceEndpointDetector.Decision.LIMIT, decision)
    }

    @Test
    fun nonPositiveChunksAreIgnored() {
        val endpoint = VoiceSileroEndpoint()
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, endpoint.accept(0, false))
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, endpoint.accept(-3_200, true))
        // No time has passed yet, so the 8 s no-speech window is still open.
        repeat(38) { endpoint.accept(chunk, false) } // 7.6 s
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, endpoint.accept(chunk, false)) // 7.8 s
        assertEquals(VoiceEndpointDetector.Decision.NO_SPEECH, endpoint.accept(chunk, false)) // 8.0 s
    }

    @Test
    fun hardLimitHasAHardBoundaryAndMinutesPrecedeIt() {
        val endpoint = VoiceSileroEndpoint()
        var decision = VoiceEndpointDetector.Decision.CONTINUE
        repeat(599) { decision = endpoint.accept(chunk, true) } // 119.8 s
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, decision)
        decision = endpoint.accept(chunk, true) // 120 s
        assertEquals(VoiceEndpointDetector.Decision.LIMIT, decision)
    }

    @Test
    fun decisionIsTerminalOnceSilenceIsReported() {
        val endpoint = VoiceSileroEndpoint()
        repeat(25) { endpoint.accept(chunk, true) }
        repeat(4) { endpoint.accept(chunk, false) }
        assertEquals(VoiceEndpointDetector.Decision.SILENCE, endpoint.accept(chunk, false))
        // Late/noisy frames cannot resurrect a finished utterance or report a second endpoint.
        assertEquals(VoiceEndpointDetector.Decision.SILENCE, endpoint.accept(chunk, true))
        assertEquals(VoiceEndpointDetector.Decision.SILENCE, endpoint.accept(chunk, false))
    }

    @Test
    fun silenceBeforeTheFirstSpeechIsNotCountedTowardHangover() {
        val endpoint = VoiceSileroEndpoint()
        repeat(10) { endpoint.accept(chunk, false) } // 2 s of room tone
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, endpoint.accept(chunk, true))
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, endpoint.accept(chunk, true))
        var decision = VoiceEndpointDetector.Decision.CONTINUE
        repeat(3) { decision = endpoint.accept(chunk, false) } // 600 ms after speech
        assertEquals(VoiceEndpointDetector.Decision.CONTINUE, decision)
        decision = endpoint.accept(chunk, false) // 800 ms, past the hangover
        assertEquals(VoiceEndpointDetector.Decision.SILENCE, decision)
    }
}
