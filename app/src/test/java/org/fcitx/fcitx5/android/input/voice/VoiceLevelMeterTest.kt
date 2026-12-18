package org.fcitx.fcitx5.android.input.voice
import org.junit.Assert.*
import org.junit.Test
class VoiceLevelMeterTest {
    @Test fun waveRespondsToQuietAudioWithoutSpikingAndStopsAtSilence() {
        val quiet = VoiceEnvelope.next(0f, .01f)
        assertTrue(quiet > .01f)
        var level = VoiceEnvelope.next(quiet, 1f)
        assertTrue(level > quiet && level < .6f)
        repeat(30) { level = VoiceEnvelope.next(level, .001f) }
        assertEquals(0f, level, 0f)
        assertEquals(0f, VoiceEnvelope.next(level, Float.NaN), 0f)
    }

    @Test fun positivePcmProducesLevelAtRealCaptureCadence() {
        val meter = VoiceLevelMeter()
        assertEquals(0f, meter.sample(ShortArray(3200), 3200, 1000)!!, 0.0001f)
        assertNull(meter.sample(ShortArray(3200) { 1000 }, 3200, 1040))
        assertTrue(meter.sample(ShortArray(3200) { 1000 }, 3200, 1200)!! > 0.1f)
    }
    @Test fun acceptsFirstSampleAtClockZeroAndClampsFullScale() {
        val meter = VoiceLevelMeter()
        assertEquals(1f, meter.sample(ShortArray(10) { Short.MAX_VALUE }, 10, 0)!!, 0.0001f)
        assertNull(meter.sample(ShortArray(0), 0, 100))
    }
}
