/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/**
 * Endpointing driven by Silero VAD probabilities instead of raw PCM energy.
 *
 * Contract: speech shorter than [MIN_SPEECH_SAMPLES] never counts as an utterance, an
 * utterance ends after [HANGOVER_SAMPLES] of VAD silence, and the hard recording limit
 * stays at 120 s. All samples still reach the decoder: this class only decides when the
 * capture should stop, it never filters PCM.
 *
 * [HANGOVER_SAMPLES] must stay equal to `VAD_MIN_SILENCE_SECONDS` in VoiceVad.kt: the VAD
 * segment is trimmed at the same silence length, so a longer hangover here would leave a
 * tail the VAD already considers silence, and a shorter one would stop the recorder before
 * the VAD's own post-roll is complete.
 */
internal class VoiceSileroEndpoint {

    private var samples = 0L
    private var speechSamples = 0L
    private var silentSamples = 0L
    private var heardSpeech = false
    private var decision = VoiceEndpointDetector.Decision.CONTINUE

    fun accept(count: Int, speech: Boolean): VoiceEndpointDetector.Decision {
        if (count <= 0 || decision != VoiceEndpointDetector.Decision.CONTINUE) return decision
        samples += count
        if (speech) {
            speechSamples += count
            silentSamples = 0
        } else if (heardSpeech) {
            silentSamples += count
        }
        if (!heardSpeech && speechSamples >= MIN_SPEECH_SAMPLES) heardSpeech = true
        decision = when {
            samples >= LIMIT_SAMPLES -> VoiceEndpointDetector.Decision.LIMIT
            heardSpeech && silentSamples >= HANGOVER_SAMPLES -> VoiceEndpointDetector.Decision.SILENCE
            !heardSpeech && samples >= NO_SPEECH_SAMPLES -> VoiceEndpointDetector.Decision.NO_SPEECH
            else -> VoiceEndpointDetector.Decision.CONTINUE
        }
        return decision
    }

    private companion object {
        const val RATE = 16_000

        /** 与 VoiceVad 的 VAD_MIN_SILENCE_SECONDS 同值：0.8 s → 0.7 s，见类注释。 */
        const val HANGOVER_SAMPLES = RATE * 7L / 10
        const val MIN_SPEECH_SAMPLES = RATE * 3L / 10
        const val NO_SPEECH_SAMPLES = RATE * 8L
        const val LIMIT_SAMPLES = RATE * 120L
    }
}
