/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verify the packaged runtime without using the microphone or external model files. */
class VoiceEngineReportInstrumentedTest {
    @Test fun packagedVoiceRuntimeLoadsWhenExplicitlyRequested() {
        val report = VoiceEngineReport.snapshot()
        assertTrue(report.reason(), report.qnnConfigPresent && report.senseVoiceConfigPresent)
        if (VoiceEngineReport.usesArmTranslation()) {
            assertFalse(report.ok)
            assertTrue(report.reason().contains("x86 translation"))
        } else {
            assertTrue(report.reason(), report.ok)
            assertEquals(VoiceEngineReport.CLASSES_VERSION, report.sherpaVersion)
        }
    }
}
