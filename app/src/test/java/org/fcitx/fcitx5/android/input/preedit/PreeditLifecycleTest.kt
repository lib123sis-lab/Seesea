/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The residue (`lirus`, `baochi`, `xuancheng`, `butong`, `chia`) came from renders that were
 * derived from stale engine state. These tests pin the three mechanisms that stop it:
 * generation invalidation, the "no composition, no preedit" hard gate, and echo suppression of
 * the spelling that was just committed.
 */
class PreeditLifecycleTest {

    private val t0 = 1_000_000L

    @Before
    fun setUp() {
        PreeditLifecycle.resetForTesting()
    }

    @After
    fun tearDown() {
        PreeditLifecycle.resetForTesting()
    }

    // ---- the late echo after a commit -------------------------------------------------------

    @Test
    fun lateEchoOfTheCommittedWordIsDropped() {
        val generation = PreeditLifecycle.commit(listOf("lirus"), now = t0)
        // The engine echoes the old composition right after CommitStringEvent.
        assertTrue(PreeditLifecycle.shouldDropEcho("li ru s", t0 + 40))
        assertFalse(PreeditLifecycle.enginePreeditVisible("lirus", generation, t0 + 40))
    }

    @Test
    fun emptyEchoNeverMatchesButAlsoNeverPaints() {
        val generation = PreeditLifecycle.commit(listOf("chia"), now = t0)
        assertFalse(PreeditLifecycle.shouldDropEcho("", t0 + 20))
        // An empty string is not a composition: the strip stays collapsed.
        assertFalse(PreeditLifecycle.enginePreeditVisible("", generation, t0 + 20))
    }

    @Test
    fun spacedEchoOfTheCommittedCompositionIsDropped() {
        PreeditLifecycle.commit(listOf("baochi"), now = t0)
        assertTrue(PreeditLifecycle.shouldDropEcho("bao chi", t0 + 80))
    }

    @Test
    fun toneMarkedEchoIsDropped() {
        PreeditLifecycle.commit(listOf("butong"), now = t0)
        assertTrue(PreeditLifecycle.shouldDropEcho("bù tóng", t0 + 80))
    }

    @Test
    fun nineKeyLettersCommittedAsChineseAreStillDropped() {
        // 九键: the chip committed 保持 while the keyboard showed `baochi`.
        PreeditLifecycle.commit(listOf("保持", "baochi"), now = t0)
        assertTrue(PreeditLifecycle.shouldDropEcho("bao chi", t0 + 120))
    }

    // ---- the hard gate: no composing span, no preedit ---------------------------------------

    @Test
    fun hostClosingTheComposingSpanImmediatelyAfterCommitHidesEverything() {
        PreeditLifecycle.onCompositionApplied("xuancheng")
        assertTrue(PreeditLifecycle.isComposing)
        // Commit lands; the host reports the span closed in the same frame.
        PreeditLifecycle.commit(listOf("xuancheng"), now = t0)
        PreeditLifecycle.onHostComposingChanged(-1, -1)
        assertFalse(PreeditLifecycle.isComposing)
        assertFalse(
            PreeditLifecycle.enginePreeditVisible(
                "xuancheng", PreeditLifecycle.currentGeneration, t0 + 30
            )
        )
    }

    @Test
    fun preeditWithoutAnyCompositionIsNeverPainted() {
        // Fresh session: the engine claims a preedit but the keyboard never opened a composition.
        assertFalse(
            PreeditLifecycle.enginePreeditVisible(
                "chia", PreeditLifecycle.currentGeneration, t0
            )
        )
        assertTrue(PreeditLifecycle.refusesPreedit("chia", t0))
        // Empty preedit is not "refused", it simply has nothing to show.
        assertFalse(PreeditLifecycle.refusesPreedit("", t0))
    }

    @Test
    fun visibleCompositionNeedsARealSpan() {
        assertFalse(PreeditLifecycle.hasVisibleComposition(-1, -1))
        assertFalse(PreeditLifecycle.hasVisibleComposition(4, 4))
        assertFalse(PreeditLifecycle.hasVisibleComposition(5, 4))
        assertTrue(PreeditLifecycle.hasVisibleComposition(4, 10))
        assertTrue(PreeditLifecycle.onHostComposingChanged(4, 10))
        assertTrue(PreeditLifecycle.isComposing)
    }

    @Test
    fun hostThatNeverReportsSpanDoesNotLoseTheStrip() {
        // WeChat/QQ style editor: it keeps answering -1/-1 while the composition is alive. That
        // answer is "unknown", not "closed", so the typed preedit must keep rendering.
        PreeditLifecycle.onCompositionApplied("lirus")
        assertFalse(PreeditLifecycle.onHostComposingChanged(-1, -1))
        assertTrue(PreeditLifecycle.isComposing)
        assertTrue(
            PreeditLifecycle.enginePreeditVisible(
                "lirus", PreeditLifecycle.currentGeneration, t0
            )
        )
    }

    @Test
    fun hostClosingAPreviouslyReportedSpanHidesImmediately() {
        PreeditLifecycle.onCompositionApplied("butong")
        assertTrue(PreeditLifecycle.onHostComposingChanged(0, 6))
        assertTrue(PreeditLifecycle.enginePreeditVisible("butong", now = t0))
        // Same editor now says the span is gone: it committed on its own, stop painting.
        assertFalse(PreeditLifecycle.onHostComposingChanged(-1, -1))
        assertFalse(PreeditLifecycle.isComposing)
        assertFalse(PreeditLifecycle.enginePreeditVisible("butong", now = t0))
    }

    // ---- generation invalidation ------------------------------------------------------------

    @Test
    fun switchingEditorsDropsTheRenderThatStartedInThePreviousOne() {
        val oldGeneration = PreeditLifecycle.currentGeneration
        PreeditLifecycle.onCompositionApplied("lirus")
        assertTrue(PreeditLifecycle.enginePreeditVisible("lirus", oldGeneration, t0))

        PreeditLifecycle.onInputStart(t0 + 5)
        assertNotEquals(oldGeneration, PreeditLifecycle.currentGeneration)
        assertTrue(PreeditLifecycle.isStale(oldGeneration))
        // Editor B must not paint editor A's letters, whatever the engine says.
        assertFalse(PreeditLifecycle.enginePreeditVisible("lirus", oldGeneration, t0 + 5))
        assertFalse(PreeditLifecycle.isComposing)
    }

    @Test
    fun finishInputDropsPendingRenders() {
        val oldGeneration = PreeditLifecycle.currentGeneration
        PreeditLifecycle.onCompositionApplied("baochi")
        PreeditLifecycle.onInputFinish(t0)
        assertTrue(PreeditLifecycle.isStale(oldGeneration))
        assertFalse(PreeditLifecycle.enginePreeditVisible("baochi", oldGeneration, t0))
    }

    @Test
    fun selectionChangeDropsPendingRendersAndEchoExpectations() {
        PreeditLifecycle.commit(listOf("butong"), now = t0)
        assertTrue(PreeditLifecycle.isEchoArmed)
        val oldGeneration = PreeditLifecycle.currentGeneration
        PreeditLifecycle.onSelectionChanged(t0 + 10)
        assertTrue(PreeditLifecycle.isStale(oldGeneration))
        assertFalse(PreeditLifecycle.isEchoArmed)
        assertFalse(PreeditLifecycle.enginePreeditVisible("butong", oldGeneration, t0 + 10))
    }

    // ---- echo window & recovery -------------------------------------------------------------

    @Test
    fun echoWindowExpiresSoARetypedWordIsNotSwallowedForever() {
        PreeditLifecycle.commit(listOf("baochi"), now = t0)
        assertTrue(PreeditLifecycle.shouldDropEcho("baochi", t0 + PreeditLifecycle.ECHO_WINDOW_MS - 1))
        assertFalse(PreeditLifecycle.shouldDropEcho("baochi", t0 + PreeditLifecycle.ECHO_WINDOW_MS + 1))
        assertFalse(PreeditLifecycle.isEchoArmed)
    }

    @Test
    fun aNewCompositionPassesAndDisarmsTheEcho() {
        PreeditLifecycle.commit(listOf("baochi"), now = t0)
        // The user keeps typing: a different composition opens.
        PreeditLifecycle.onCompositionApplied("baoc")
        val generation = PreeditLifecycle.currentGeneration
        assertTrue(PreeditLifecycle.enginePreeditVisible("baoc", generation, t0 + 500))
        // The mismatch disarmed the old echo.
        assertFalse(PreeditLifecycle.shouldDropEcho("baochi", t0 + 500))
    }

    @Test
    fun commaSeparatedSpellingVariantsAllMatch() {
        PreeditLifecycle.commit(listOf("ni bu shi"), now = t0)
        assertTrue(PreeditLifecycle.shouldDropEcho("nibushi", t0 + 10))
        assertTrue(PreeditLifecycle.shouldDropEcho("ni bu shi", t0 + 10))
    }

    @Test
    fun emptyCommitLeavesNothingArmed() {
        PreeditLifecycle.commit(listOf(null, ""), now = t0)
        assertFalse(PreeditLifecycle.isEchoArmed)
        assertFalse(PreeditLifecycle.shouldDropEcho("lirus", t0 + 10))
    }

    @Test
    fun lastShownPreeditTracksTheAppliedComposition() {
        PreeditLifecycle.onCompositionApplied("xuancheng")
        assertEquals("xuancheng", PreeditLifecycle.lastShownPreedit)
        PreeditLifecycle.commit(listOf("xuancheng"), now = t0)
        assertEquals("", PreeditLifecycle.lastShownPreedit)
    }
}
