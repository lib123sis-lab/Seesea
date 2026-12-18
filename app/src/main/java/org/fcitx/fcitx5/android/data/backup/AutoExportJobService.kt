// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log

/** Runs [AutoExportRunner] off the main thread; a failure asks JobScheduler for a retry. */
class AutoExportJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        Thread({
            val ok = runCatching { AutoExportRunner.run(app) }
                .onFailure { Log.w(TAG, "automatic export failed", it) }
                .isSuccess
            jobFinished(params, !ok)
        }, "auto-export").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    private companion object {
        const val TAG = "AutoExportJobService"
    }
}
