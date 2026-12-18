// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferProgressPulseTest {
    @Test fun rateExcludesApprovalAndNeverLeaksBetweenFiles() {
        val meter = TransferRate()
        org.junit.Assert.assertNull(meter.sample(0, 0, 900, 0))
        org.junit.Assert.assertNull(meter.sample(0, 100, 900, 50000))
        org.junit.Assert.assertEquals(TransferRate.Sample(400, 2), meter.sample(0, 300, 900, 50500))
        org.junit.Assert.assertEquals(TransferRate.Sample(400, 1), meter.sample(0, 500, 900, 50600))
        org.junit.Assert.assertNull(meter.sample(1, 100, 900, 52000))
        org.junit.Assert.assertNull(meter.sample(1, 900, 900, 54000))
        org.junit.Assert.assertNull(meter.sample(1, 0, 0, 55000))
    }

    @Test fun newFilesAndTheirFinalChunksAlwaysReachTheUi() {
        val pulse = TransferProgressPulse()
        assertTrue(pulse.shouldReport(0, 1, 10, 1000))
        assertFalse(pulse.shouldReport(0, 2, 10, 1099))
        assertTrue(pulse.shouldReport(0, 3, 10, 1100))
        assertTrue(pulse.shouldReport(0, 10, 10, 1101))
        assertTrue(pulse.shouldReport(1, 1, 10, 1102))
        assertTrue(pulse.shouldReport(1, 10, 10, 1103))
        assertTrue(pulse.shouldReport(2, 0, 0, 1104))
    }
}
