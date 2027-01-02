// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.BuildConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal object UpdateChecks {
    private const val PERIODIC = 0x53454131
    private const val INITIAL = 0x53454132
    private const val ENABLED = "enabled"
    private const val DAYS = "days"
    private const val AVAILABLE_FOR = "available_for"
    const val PENDING = "pending_release"
    val periods = listOf(1, 3, 7)
    fun interval(days: Int) = TimeUnit.DAYS.toMillis(days.takeIf { it in periods }?.toLong() ?: 1L)
    fun prefs(context: Context) = context.getSharedPreferences("release_checks", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, false)
    fun days(context: Context) = prefs(context).getInt(DAYS, 1).takeIf { it in periods } ?: 1

    fun initializeFreshInstall(context: Context) {
        val saved = prefs(context)
        if (saved.contains(ENABLED) || saved.contains(DAYS)) return
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (info.firstInstallTime > 0L && info.firstInstallTime == info.lastUpdateTime)
            configure(context, true, 7)
    }

    fun configure(context: Context, enable: Boolean, days: Int) {
        val first = !enabled(context)
        prefs(context).edit().putBoolean(ENABLED, enable).putInt(DAYS, days).apply()
        sync(context, first)
    }

    /** Apply the stored preference after a settings transaction without rewriting partial imports. */
    fun sync(context: Context, initial: Boolean? = null) {
        val enable = enabled(context)
        if (!enable) prefs(context).edit().remove(AVAILABLE_FOR).remove(PENDING).apply()
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (!enable) {
            scheduler.cancel(INITIAL)
            scheduler.cancel(PERIODIC)
            return
        }
        fun request(id: Int) = JobInfo.Builder(id, ComponentName(context, UpdateCheckJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
        val first = initial ?: scheduler.allPendingJobs.none { it.id == PERIODIC || it.id == INITIAL }
        scheduler.schedule(request(PERIODIC).setPeriodic(interval(days(context))).build())
        if (first) scheduler.schedule(request(INITIAL).build())
    }

    fun showBadge(context: Context) = showBadge(enabled(context),
        prefs(context).getInt(AVAILABLE_FOR, -1), BuildConfig.VERSION_CODE)

    fun showBadge(enabled: Boolean, availableFor: Int, installed: Int) =
        enabled && availableFor == installed

    fun brief(notes: String): String {
        val text = notes.trim()
        val excerpt = text.lineSequence().take(4).joinToString("\n").take(240)
        return if (excerpt.length < text.length) excerpt.dropLastWhile { it.isHighSurrogate() } + "…"
            else excerpt
    }

    fun pending(payload: String?, installed: String, code: Int): AndroidRelease.Update? {
        if (payload == null || payload.length > 8192) return null
        return try {
            val update = Json.decodeFromString<AndroidRelease.Update>(payload)
            update.takeIf { it.newerThan(installed, code) && AndroidRelease.validAsset(it) }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    // Both checks run on the main thread after fetching metadata. Coalesce detections
    // while the settings app is closed, but let a later check prompt again after dismissal.
    fun record(context: Context, update: AndroidRelease.Update, manual: Boolean = false): Boolean {
        val automatic = enabled(context)
        if (!automatic && !manual) return false
        val newer = update.newerThan(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        val edit = prefs(context).edit()
        if (automatic) edit.putInt(AVAILABLE_FOR, if (newer) BuildConfig.VERSION_CODE else -1)
        if (newer) edit.putString(PENDING, Json.encodeToString(update)) else edit.remove(PENDING)
        edit.apply()
        return newer
    }
}

internal class UpdateCheckJob : JobService() {
    private val scope = MainScope()
    private val tasks = mutableMapOf<Int, Job>()
    private val lock = Mutex()

    override fun onStartJob(params: JobParameters): Boolean {
        if (!UpdateChecks.enabled(this)) return false
        tasks[params.jobId] = scope.launch {
            val retry = try {
                lock.withLock {
                    if (UpdateChecks.enabled(this@UpdateCheckJob)) {
                        val release = withContext(Dispatchers.IO) { AndroidRelease.latest() }
                        UpdateChecks.record(this@UpdateCheckJob, release)
                    }
                }
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                true
            }
            tasks.remove(params.jobId)
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        tasks.remove(params.jobId)?.cancel()
        return UpdateChecks.enabled(this)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
