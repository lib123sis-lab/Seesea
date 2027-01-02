// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.assertEquals
import org.junit.Test

class StripDrawQueueTest {
    @Test fun onlyTheFirstCallbackMayConsumeAnUpgradedPage() {
        val q = StripDrawQueue()
        for (upgrade in listOf(false, true)) {
            if (upgrade) q.request(false)
            assertEquals(false, q.promptPending)
            q.request(true)
            assertEquals(true, q.promptPending)
            q.request(false)
            assertEquals(true, q.promptPending)
            assertEquals(true, q.consume())
            assertEquals(false, q.promptPending)
            assertEquals(false, q.consume())
        }
    }

    @Test fun emptyStripCanUpgradeAnOutstandingFrameOnce() {
        val q = StripDrawQueue()
        assertEquals(StripDrawQueue.Action.FRAME, q.request(false))
        assertEquals(StripDrawQueue.Action.UPGRADE, q.request(true))
        repeat(64) { assertEquals(StripDrawQueue.Action.KEEP, q.request(it % 2 == 1)) }
        assertEquals(true, q.consume())
        assertEquals(false, q.consume())
        assertEquals(false, q.scheduled)
    }

    @Test fun immediateAndOrdinaryFramesResetAfterFlushOrTouchDeferral() {
        val q = StripDrawQueue()
        assertEquals(StripDrawQueue.Action.POST, q.request(true))
        assertEquals(StripDrawQueue.Action.KEEP, q.request(false))
        assertEquals(true, q.consume())
        assertEquals(StripDrawQueue.Action.FRAME, q.request(false))
        repeat(40) { assertEquals(StripDrawQueue.Action.KEEP, q.request(false)) }
        assertEquals(true, q.scheduled)
        assertEquals(true, q.consume())
    }
}
