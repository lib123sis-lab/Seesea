// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.backup.AutoExportScheduler.Change.CANCEL
import org.fcitx.fcitx5.android.data.backup.AutoExportScheduler.Change.KEEP
import org.fcitx.fcitx5.android.data.backup.AutoExportScheduler.Change.SCHEDULE
import org.fcitx.fcitx5.android.data.backup.AutoExportScheduler.Plan
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoExportScheduleTest {
    private val day = 86_400_000L
    private val week = 7 * day
    private val now = 50 * day

    private fun plan(
        interval: Long? = week,
        last: Long = 0,
        pendingInterval: Long? = week,
        catchUp: Boolean = false
    ) = AutoExportScheduler.plan(interval, last, now, pendingInterval, catchUp)

    @Test fun firstRunRetainsOnePeriodicAndOneCatchUpAcrossRestarts() {
        assertEquals(Plan(SCHEDULE, SCHEDULE), plan(pendingInterval = null))
        repeat(18) {
            assertEquals(Plan(KEEP, KEEP), plan(catchUp = true))
        }
    }

    @Test fun nextSyncRepairsOnlyTheMissingJob() {
        assertEquals(Plan(SCHEDULE, KEEP), plan(pendingInterval = null, catchUp = true))
        assertEquals(Plan(KEEP, SCHEDULE), plan())
        assertEquals(Plan(SCHEDULE, KEEP), plan(last = now, pendingInterval = null))
    }

    @Test fun exactDeadlineCatchesUpOnceWithoutPostponingPeriodic() {
        for (interval in listOf(day, week, 30 * day)) {
            assertEquals(Plan(KEEP, KEEP), plan(interval, now - interval + 1, interval))
            assertEquals(Plan(KEEP, SCHEDULE), plan(interval, now - interval, interval))
            assertEquals(Plan(KEEP, KEEP), plan(interval, now - interval - 1, interval, true))
        }
    }

    @Test fun changingFrequencyReevaluatesPendingWork() {
        assertEquals(Plan(SCHEDULE, SCHEDULE), plan(day, now - 2 * day))
        assertEquals(Plan(SCHEDULE, CANCEL), plan(30 * day, now - week, catchUp = true))
        assertEquals(Plan(SCHEDULE, KEEP), plan(30 * day, catchUp = true))
    }

    @Test fun completedCatchUpAndClockRollbackDoNotStartAnotherExport() {
        assertEquals(Plan(KEEP, CANCEL), plan(last = now, catchUp = true))
        assertEquals(Plan(KEEP, KEEP), plan(last = now + 1))
    }

    @Test fun disabledAlwaysCancelsBothEvenIfRunningJobsAreNotListed() {
        assertEquals(Plan(CANCEL, CANCEL), plan(interval = null, pendingInterval = null))
        assertEquals(Plan(CANCEL, CANCEL), plan(interval = null, catchUp = true))
    }
}
