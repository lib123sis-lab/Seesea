// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.R

internal class UpdateService : Service() {
    data class Status(val message: String, val ready: File? = null, val running: Boolean = false)
    companion object {
        private const val ID = 17342
        private const val CHANNEL = "seesea-update"
        val status = MutableStateFlow<Status?>(null)
        fun start(context: Context, update: AndroidRelease.Update) {
            val data = Json.encodeToString(AndroidRelease.Update.serializer(), update)
            ContextCompat.startForegroundService(context, Intent(context, UpdateService::class.java).putExtra("update", data))
        }
        fun pause(context: Context) {
            context.stopService(Intent(context, UpdateService::class.java))
            status.value = null
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var active: Job? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private fun notification(message: String): Notification {
        if (Build.VERSION.SDK_INT >= 26)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.update_check), NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        if (open != null) builder.setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
        return builder.setContentTitle("Seesea").setContentText(message).setSmallIcon(android.R.drawable.stat_sys_download)
            .setOnlyAlertOnce(true).setOngoing(true).build()
    }

    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (active?.isActive == true) return START_REDELIVER_INTENT
        val label = getString(R.string.update_downloading)
        startForeground(ID, notification(label))
        status.value = Status(label, running = true)
        active = scope.launch {
            try {
                val update = Json.decodeFromString<AndroidRelease.Update>(requireNotNull(intent?.getStringExtra("update")))
                val file = ApkTransfer.lock.withLock { download(update) }
                ensureActive()
                status.value = Status(getString(R.string.update_install, update.label), file)
            } catch (e: CancellationException) {
                throw e
            } catch (_: ApkTransfer.StorageFailure) {
                ensureActive()
                status.value = Status(getString(R.string.i18n_dict_err_storage))
            } catch (_: Exception) {
                ensureActive()
                status.value = Status(getString(R.string.update_failed))
            } finally {
                if (isActive) stopSelf()
            }
        }
        return START_REDELIVER_INTENT
    }

    private suspend fun report(text: String) {
        currentCoroutineContext().ensureActive()
        status.value = Status(text, running = true)
        runCatching { manager.notify(ID, notification(text)) }
    }

    private suspend fun receive(asset: ReleaseTransport.Release, file: File, routes: List<String>, hashes: List<String>) {
        val start = SystemClock.elapsedRealtime()
        var last = 0L
        var initial = -1
        val guard = Any()
        ApkTransfer.fetch(asset, file, routes, hashes) { index, percent ->
            synchronized(guard) {
                val now = SystemClock.elapsedRealtime()
                if (initial < 0 || percent < initial) initial = percent
                if (now - last >= 750 || percent == 100) {
                    last = now
                    val rate = asset.size * (percent - initial) * 10L / maxOf(1L, now - start)
                    val eta = if (rate > 0) (asset.size * (100 - percent) / 100 / rate).toString() else "—"
                    val label = if (index < 0) getString(R.string.parallel_progress, -index, percent)
                        else getString(R.string.update_progress, index + 1, percent)
                    val text = label + " · " + Formatter.formatFileSize(this, rate) + "/s · " + eta + " s"
                    if (scope.isActive) {
                        status.value = Status(text, running = true)
                        runCatching { manager.notify(ID, notification(text)) }
                    }
                }
            }
        }
    }

    // Resume files may be sparse even when length() reports the entire asset.
    private fun allocatedBytes(file: File) =
        runCatching { android.system.Os.stat(file.path).st_blocks * 512L }.getOrDefault(0L)

    private suspend fun download(update: AndroidRelease.Update): File {
        val dir = File(cacheDir, "updates").apply { mkdirs() }
        val full = update.asset
        val target = File(dir, full.sha256 + ".apk")
        val source = File(applicationInfo.sourceDir)
        val stale = System.currentTimeMillis() - 86400000L
        dir.listFiles()?.forEach {
            if ((it.extension == "apk" && it != target) || it.extension in setOf("fallback", "rebuild") ||
                (it.extension in setOf("part", "resume") && it.lastModified() < stale)) it.delete()
        }
        if (target.length() == full.size && UpdatePlan.fileHash(target) == full.sha256 &&
            runCatching { AndroidRelease.verify(this, target, update) }.isSuccess) return target
        target.delete()
        val plan = UpdatePlan.lookup(full)
        val routes = plan?.routes.orEmpty()
        val deltas = plan?.deltas.orEmpty().filter { it.baseSize == source.length() }
        if (deltas.isNotEmpty() && dir.usableSpace >= full.size) {
            val oldHash = try {
                UpdatePlan.fileHash(source)
            } catch (_: java.io.IOException) {
                currentCoroutineContext().ensureActive()
                report(getString(R.string.update_full_retry))
                null
            }
            val delta = deltas.firstOrNull { it.base == oldHash }
            if (delta != null) {
                val patch = File(dir, delta.sha + ".part")
                val result = File(dir, full.sha256 + ".rebuild")
                try {
                    val code = update.code
                    var saved = code?.let { runCatching { UpdateDownloads.find(this, it, delta.sha) }.getOrNull() }
                    currentCoroutineContext().ensureActive()
                    if (saved == null) {
                        if (!UpdateSpace.canRebuild(dir.usableSpace, full.size, delta.size, allocatedBytes(patch))) {
                            throw ApkTransfer.StorageFailure()
                        }
                        receive(delta.asset(full), patch, routes, delta.hashes)
                        // A read-only or full public volume must not force another 1+ GiB download.
                        if (UpdateSpace.canRebuild(dir.usableSpace, full.size, delta.size, 0)) {
                            saved = code?.let { runCatching { UpdateDownloads.publish(this, it, delta.sha, patch) }.getOrNull() }
                        }
                        currentCoroutineContext().ensureActive()
                    }
                    report(getString(R.string.update_rebuilding))
                    if (saved != null) {
                        UpdateDownloads.open(this, saved).use {
                            patch.delete()
                            UpdatePlan.restore(source, it, result, full)
                        }
                    } else {
                        UpdatePlan.restore(source, patch, result, full)
                    }
                    AndroidRelease.verify(this, result, update)
                    check(result.renameTo(target))
                    patch.delete()
                    return target
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    result.delete()
                    if (!File(patch.path + ".resume").isFile) patch.delete()
                    report(getString(R.string.update_full_retry))
                }
            }
        }
        val temp = File(dir, full.sha256 + ".part")
        val allocated = allocatedBytes(temp)
        if (dir.usableSpace < full.size - allocated.coerceIn(0L, full.size)) throw ApkTransfer.StorageFailure()
        receive(full, temp, routes, plan?.hashes.orEmpty())
        currentCoroutineContext().ensureActive()
        AndroidRelease.verify(this, temp, update)
        check(temp.renameTo(target))
        return target
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        scope.cancel()
        status.value = Status(getString(R.string.update_failed))
        stopSelf()
    }
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
