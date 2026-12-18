/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies the on-demand runtime without a microphone, a downloaded model, or personal data. */
class VoiceEngineReportInstrumentedTest {
    @Test fun packagedVoiceRuntimeLoadsWhenExplicitlyRequested() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val report = VoiceEngineReport.snapshot(context)
        assertTrue(report.reason(), report.ok)
    }
}
