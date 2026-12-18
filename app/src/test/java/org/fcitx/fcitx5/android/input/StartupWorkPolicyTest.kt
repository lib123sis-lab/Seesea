/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.input.StartupWorkPolicy.Placement
import org.fcitx.fcitx5.android.input.StartupWorkPolicy.Task
import org.fcitx.fcitx5.android.input.StartupWorkPolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupWorkPolicyTest {

    @Test
    fun viewConstructionMustBlockTheFirstFrame() {
        for (task in listOf(Task.ENSURE_VIEW, Task.CONFIGURE_WINDOW, Task.INPUT_DEVICE_EVAL, Task.INPUT_VIEW_START)) {
            assertEquals("$task builds the first frame", Placement.BEFORE_FIRST_FRAME, StartupWorkPolicy.placement(task))
            assertFalse("$task must not be deferred", StartupWorkPolicy.canDefer(task))
        }
    }

    @Test
    fun themeRefreshBlocksBecauseItPicksTheFirstFramePalette() {
        // 主题状态决定 activeTheme，而 View 的调色板在构造时绑定；挪到首帧后只会多一次重建。
        assertEquals(Placement.BEFORE_FIRST_FRAME, StartupWorkPolicy.placement(Task.THEME_SYSTEM_STATE))
        assertFalse(StartupWorkPolicy.canDefer(Task.THEME_SYSTEM_STATE))
    }

    @Test
    fun navbarAndCharacterAnimationAreFirstFramePixelsNotDeferrable() {
        assertEquals(Placement.BEFORE_FIRST_FRAME, StartupWorkPolicy.placement(Task.NAVBAR_REFRESH))
        assertEquals(Placement.BEFORE_FIRST_FRAME, StartupWorkPolicy.placement(Task.CHARACTER_WELCOME))
    }

    @Test
    fun feedbackSyncIsTheOnlyDeferrableTask() {
        assertEquals(listOf(Task.FEEDBACK_SYSTEM_PREFS), StartupWorkPolicy.deferrableTasks())
        assertTrue(StartupWorkPolicy.canDefer(Task.FEEDBACK_SYSTEM_PREFS))
    }

    @Test
    fun blockingAndDeferrableTasksPartitionEveryTask() {
        val blocking = StartupWorkPolicy.blockingTasks()
        val deferrable = StartupWorkPolicy.deferrableTasks()
        assertEquals(Task.entries.size, blocking.size + deferrable.size)
        assertTrue("no task may be both", blocking.intersect(deferrable.toSet()).isEmpty())
        assertEquals(Task.entries.toSet(), (blocking + deferrable).toSet())
    }

    @Test
    fun canDeferAlwaysMatchesPlacementForEveryTask() {
        for (task in Task.entries) {
            assertEquals(
                "$task placement/canDefer disagree",
                StartupWorkPolicy.placement(task) == Placement.AFTER_FIRST_FRAME,
                StartupWorkPolicy.canDefer(task),
            )
        }
    }

    @Test
    fun taskIdsAreUniqueAndLogSafe() {
        val ids = Task.entries.map { it.id }
        assertEquals("log tag ids must be unique", ids.size, ids.toSet().size)
        for (id in ids) {
            assertTrue("bad log id: $id", Regex("""[A-Za-z][A-Za-z0-9.]*""").matches(id))
        }
        // 观测点名字是外部契约（报告、日志过滤都靠它），改动必须是有意为之。
        assertEquals("view", Task.ENSURE_VIEW.id)
        assertEquals("feedback", Task.FEEDBACK_SYSTEM_PREFS.id)
        assertEquals("theme", Task.THEME_SYSTEM_STATE.id)
    }

    @Test
    fun budgetsMatchTheG61Contract() {
        assertEquals(40L, StartupWorkPolicy.TARGET_FIRST_FRAME_MS)
        assertEquals(16L, StartupWorkPolicy.SEGMENT_BUDGET_MS)
    }

    @Test
    fun alreadyFastColdStartIsReportedAsWithinBudget() {
        assertEquals(Verdict.ALREADY_WITHIN_BUDGET, StartupWorkPolicy.verdict(38L, 0L))
        assertEquals(Verdict.ALREADY_WITHIN_BUDGET, StartupWorkPolicy.verdict(12L, 3L))
    }

    @Test
    fun exactBudgetCountsAsWithinBudget() {
        assertEquals(Verdict.ALREADY_WITHIN_BUDGET, StartupWorkPolicy.verdict(40L, 0L))
    }

    @Test
    fun currentBaselineNeedsArchitectureEvenAfterDeferral() {
        // 真机 ~85ms，可延后部分按 3ms 上限算：85 - 3 = 82 > 40。
        assertEquals(Verdict.NEEDS_ARCHITECTURE, StartupWorkPolicy.verdict(85L, 3L))
        assertEquals(82L, StartupWorkPolicy.remainingMs(85L, 3L))
    }

    @Test
    fun deferralCanBeEnoughWhenTheGapIsSmall() {
        assertEquals(Verdict.ACHIEVABLE_BY_DEFERRAL, StartupWorkPolicy.verdict(50L, 15L))
        // 扣掉之后刚好等于预算，也算达标。
        assertEquals(Verdict.ACHIEVABLE_BY_DEFERRAL, StartupWorkPolicy.verdict(50L, 10L))
        assertEquals(40L, StartupWorkPolicy.remainingMs(50L, 10L))
    }

    @Test
    fun negativeOrUnknownDeferrableTimeDoesNotInflateTheGain() {
        assertEquals(Verdict.NEEDS_ARCHITECTURE, StartupWorkPolicy.verdict(85L, -10L))
        assertEquals(85L, StartupWorkPolicy.remainingMs(85L, -10L))
        assertEquals(0L, StartupWorkPolicy.deferrableSavingMs(-10L))
        assertEquals(0L, StartupWorkPolicy.remainingMs(5L, 99L))
    }

    @Test
    fun verdictHonoursACustomTarget() {
        assertEquals(Verdict.ALREADY_WITHIN_BUDGET, StartupWorkPolicy.verdict(85L, 0L, targetMs = 100L))
        assertEquals(Verdict.ACHIEVABLE_BY_DEFERRAL, StartupWorkPolicy.verdict(85L, 20L, targetMs = 70L))
    }
}
