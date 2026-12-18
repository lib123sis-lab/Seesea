/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.preedit.CommitPreeditGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitPreeditGuardTest {

    @Test
    fun ignoresOnlyTheJustCommittedComposition() {
        val guard = CommitPreeditGuard(windowNanos = 200)
        guard.record("jigeiwo", now = 1_000)
        assertTrue(guard.shouldIgnore("jigeiwo", now = 1_100))
        assertFalse(guard.shouldIgnore("jigeiwo", now = 1_300))
        assertFalse(guard.shouldIgnore("jigeiwo", now = 1_301))
    }

    @Test
    fun differentOrEmptyPreeditClearsTheGuard() {
        val guard = CommitPreeditGuard(windowNanos = 1_000)
        guard.record("jigeiwo", now = 10)
        assertFalse(guard.shouldIgnore("niha", now = 20))
        assertFalse(guard.shouldIgnore("jigeiwo", now = 30))
    }

    @Test
    fun emptyCompositionDoesNotArmTheGuard() {
        val guard = CommitPreeditGuard(windowNanos = 1_000)
        guard.record("", now = 10)
        assertFalse(guard.shouldIgnore("jigeiwo", now = 20))
    }

    @Test
    fun syllableSeparatorsFromTheEngineStillMatch() {
        val guard = CommitPreeditGuard(windowNanos = 1_000)
        guard.record("jigeiwo", now = 10)
        // libime ships the preedit as `ji gei wo`; the commit used the merged form.
        assertTrue(guard.shouldIgnore("ji gei wo", now = 20))
    }

    @Test
    fun mergedRecordMatchesSeparatedEchoAndViceVersa() {
        val guard = CommitPreeditGuard(windowNanos = 1_000)
        guard.record("ji gei wo", now = 10)
        assertTrue(guard.shouldIgnore("jigeiwo", now = 20))
    }

    @Test
    fun defaultGuardDropsTheEchoWithinItsWindowAndThenExpires() {
        val guard = CommitPreeditGuard()
        guard.record("nibushi", now = 1_000)
        // 迟到的回显在窗口内仍然要被丢掉（分隔符/无分隔符两种写法）。
        assertTrue(guard.shouldIgnore("ni bu shi", now = 500_000_000L))
        assertTrue(guard.shouldIgnore("nibushi", now = 1_900_000_000L))
        // 窗口（2s）之后必须自动失效：否则提交后重打同一串拼音会被误判成回显、候选条整条消失。
        assertFalse(guard.shouldIgnore("nibushi", now = 3_000_000_000L))
        assertFalse(guard.shouldIgnore("nibushi", now = 3_000_000_001L))
    }

    @Test
    fun emptyEchoDoesNotDisarmSoTheLateStalePreeditIsStillDropped() {
        val guard = CommitPreeditGuard()
        guard.record("nibushi", now = 1_000)
        // Hosts clear the composition right after commitText; that empty event arrives first.
        assertFalse(guard.shouldIgnore("", now = 1_001))
        // ...and the real stale echo can come after it.
        assertTrue(guard.shouldIgnore("ni bu shi", now = 1_002))
    }

    @Test
    fun toneMarkedEchoStillMatchesThePlainCommit() {
        val guard = CommitPreeditGuard()
        guard.record("nibushi", now = 1_000)
        assertTrue(guard.shouldIgnore("nǐ bù shì", now = 1_001))
    }
}
