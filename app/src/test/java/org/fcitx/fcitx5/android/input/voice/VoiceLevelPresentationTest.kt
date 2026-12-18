// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceLevelPresentationTest {
    @Test fun silenceAndSubPercentLevelsAreDistinguishable() {
        assertEquals("0", VoiceLevelPresentation.percent(0f, Locale.US))
        assertEquals("<0.1", VoiceLevelPresentation.percent(0.0001f, Locale.US))
        assertEquals("0.2", VoiceLevelPresentation.percent(0.002f, Locale.US))
        assertEquals("0.9", VoiceLevelPresentation.percent(0.009f, Locale.US))
    }

    @Test fun normalScaleClampsInvalidValuesAndRespectsDecimalLocale() {
        assertEquals("0", VoiceLevelPresentation.percent(Float.NaN, Locale.US))
        assertEquals("0", VoiceLevelPresentation.percent(-1f, Locale.US))
        assertEquals("1", VoiceLevelPresentation.percent(0.01f, Locale.US))
        assertEquals("42", VoiceLevelPresentation.percent(0.425f, Locale.US))
        assertEquals("100", VoiceLevelPresentation.percent(2f, Locale.US))
        assertEquals("0,2", VoiceLevelPresentation.percent(0.002f, Locale.GERMANY))
    }

    @Test fun measuredLowPcmIsDisplayedWithoutChangingMeterScale() {
        val meter = VoiceLevelMeter()
        assertEquals("0", VoiceLevelPresentation.percent(meter.sample(ShortArray(320), 320, 0)!!, Locale.US))
        val quiet = meter.sample(ShortArray(320) { 11 }, 320, 200)!!
        assertEquals("0.2", VoiceLevelPresentation.percent(quiet, Locale.US))
    }
}
