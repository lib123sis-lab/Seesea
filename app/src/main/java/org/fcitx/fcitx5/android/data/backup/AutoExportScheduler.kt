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

    fun sync(context: Context) {
        val app = context.applicationContext
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        if (!AutoExportPrefs.enabled(app)) {
            scheduler.cancel(JOB_ID)
            scheduler.cancel(CATCH_UP_JOB_ID)
            return
        }
        val component = ComponentName(app, AutoExportJobService::class.java)
        val interval = AutoExportPrefs.period(app).days * DAY_MS
        scheduler.schedule(
            JobInfo.Builder(JOB_ID, component)
                .setPeriodic(interval)
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                .build()
        )
        val lastRun = AutoExportPrefs.lastRun(app)
        if (lastRun == 0L || System.currentTimeMillis() - lastRun >= interval) {
            scheduler.schedule(
                JobInfo.Builder(CATCH_UP_JOB_ID, component)
                    .setOverrideDeadline(0L)
                    .setPersisted(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                    .build()
            )
        }
    }
}
