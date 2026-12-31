// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context

/** Keeps the persisted periodic auto-export job in sync with the user preference. */
object AutoExportScheduler {
    private const val JOB_ID = 0x4155544F
    private const val CATCH_UP_JOB_ID = 0x41555450
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val CATCH_UP_DELAY_MS = 10_000L
    private const val CATCH_UP_DEADLINE_MS = 20_000L

    internal enum class Change { KEEP, SCHEDULE, CANCEL }
    internal data class Plan(val periodic: Change, val catchUp: Change)

    internal fun plan(
        interval: Long?, lastRun: Long, now: Long, pendingInterval: Long?, catchUpPending: Boolean
    ): Plan {
        // A running job may not appear in the pending list on older releases.
        if (interval == null) return Plan(Change.CANCEL, Change.CANCEL)
        val due = lastRun == 0L || now - lastRun >= interval
        return Plan(
            periodic = if (pendingInterval == interval) Change.KEEP else Change.SCHEDULE,
            catchUp = when {
                due == catchUpPending -> Change.KEEP
                due -> Change.SCHEDULE
                else -> Change.CANCEL
            }
        )
    }

    @Synchronized
    fun sync(context: Context) {
        val app = context.applicationContext
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        val component = ComponentName(app, AutoExportJobService::class.java)
        val interval = if (AutoExportPrefs.enabled(app)) AutoExportPrefs.period(app).days * DAY_MS else null
        // One snapshot works on API 23. Replacing a job with its own id can stop
        // the current run, reset its retry delay or postpone its periodic window.
        val pending = if (interval == null) emptyList() else scheduler.allPendingJobs.orEmpty()
        @Suppress("DEPRECATION")
        fun scheduled(id: Int, periodic: Boolean) = pending.firstOrNull {
            it.id == id && it.service == component && it.isPersisted && it.isPeriodic == periodic &&
                it.networkType == JobInfo.NETWORK_TYPE_NONE
        }
        val changes = plan(
            interval, if (interval == null) 0L else AutoExportPrefs.lastRun(app), System.currentTimeMillis(),
            scheduled(JOB_ID, true)?.intervalMillis, scheduled(CATCH_UP_JOB_ID, false) != null
        )
        fun applyChange(id: Int, change: Change) {
            when (change) {
                Change.KEEP -> Unit
                Change.CANCEL -> scheduler.cancel(id)
                Change.SCHEDULE -> {
                    val job = JobInfo.Builder(id, component)
                        .setPersisted(true)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                    if (id == JOB_ID) job.setPeriodic(requireNotNull(interval))
                    // Leave startup room for the editor. Later launches keep the original deadline.
                    else job.setMinimumLatency(CATCH_UP_DELAY_MS).setOverrideDeadline(CATCH_UP_DEADLINE_MS)
                    scheduler.schedule(job.build())
                }
            }
        }
        applyChange(JOB_ID, changes.periodic)
        applyChange(CATCH_UP_JOB_ID, changes.catchUp)
    }
}
