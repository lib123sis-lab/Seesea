/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import org.fcitx.fcitx5.android.core.DebugBus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * P0-1 diagnostics: the trace must be silent unless armed, and a swallowed stale preedit must
 * leave the visible preview empty (otherwise the typed pinyin stays above the candidate bar).
 */
class PreeditTraceTest {

    @Before
    fun setUp() {
        PreeditTrace.resetForTesting()
        DebugBus.clear()
    }

    @After
    fun tearDown() {
        PreeditTrace.resetForTesting()
        DebugBus.clear()
    }

    @Test
    fun guardHitLeavesNoPreview() {
        val guard = CommitPreeditGuard(windowNanos = 1_000)
        guard.record("jigeiwo", now = 10)
        PreeditTrace.previewShown("jigeiwo")
        assertEquals("jigeiwo", PreeditTrace.preview)

        assertTrue(guard.shouldIgnore("jigeiwo", now = 20))
        assertEquals("", PreeditTrace.preview)
        assertTrue(PreeditTrace.guardHit)
    }

    @Test
    fun traceIsSilentByDefault() {
        assertFalse(PreeditTrace.enabled)

        PreeditTrace.record("jigeiwo")
        PreeditTrace.previewShown("jigeiwo")
        PreeditTrace.hit("jigeiwo")
        PreeditTrace.commit("不是你", "jigeiwo", null)

        assertEquals(0, DebugBus.size())
    }

    @Test
    fun enabledTraceEmitsRecordPreviewHitCommit() {
        PreeditTrace.enabled = true

        PreeditTrace.record("ji gei wo")
        PreeditTrace.previewShown("ji gei wo")
        PreeditTrace.hit("ji gei wo")
        PreeditTrace.commit(committed = "不是你", preeditBefore = "ji gei wo", previewAfter = null)

        val messages = DebugBus.snapshot().map { it.message }
        assertEquals(4, messages.size)
        assertTrue(messages.all { it.startsWith(PreeditTrace.TAG) })
        assertTrue(messages.any { it.contains("kind=RECORD") })
        assertTrue(messages.any { it.contains("kind=PREVIEW") && it.contains("preeditLength=9") })
        assertTrue(messages.any { it.contains("kind=HIT") && it.contains("guardHit=true") })
        assertTrue(messages.any { it.contains("kind=COMMIT") && it.contains("committedLength=3") })
        assertTrue(messages.none { it.contains("ji gei wo") || it.contains("不是你") })
    }

    @Test
    fun mismatchClearsGuardWithoutReportingHit() {
        PreeditTrace.enabled = true
        val guard = CommitPreeditGuard(windowNanos = 1_000)
        guard.record("jigeiwo", now = 10)
        PreeditTrace.previewShown("jigeiwo")

        assertFalse(guard.shouldIgnore("niha", now = 20))
        assertFalse(PreeditTrace.guardHit)
        // A mismatch only disarms the guard: `niha` is a new composition the user really typed,
        // so the strip keeps showing it. Only a hit may blank the preview.
        assertEquals("jigeiwo", PreeditTrace.preview)

        val messages = DebugBus.snapshot().map { it.message }
        assertTrue(messages.any { it.contains("kind=CLEAR") && it.contains("reason=mismatch") })
        assertTrue(messages.none { it.contains("kind=HIT") })
    }

    @Test
    fun expiredGuardWindowClearsWithReason() {
        PreeditTrace.enabled = true
        val guard = CommitPreeditGuard(windowNanos = 100)
        guard.record("jigeiwo", now = 10)

        // Matches the recorded spelling, but the 2s/100ns window already elapsed.
        assertFalse(guard.shouldIgnore("jigeiwo", now = 5_000))
        assertFalse(PreeditTrace.guardHit)

        val messages = DebugBus.snapshot().map { it.message }
        assertTrue(messages.any { it.contains("kind=CLEAR") && it.contains("reason=expired") })
    }
}
