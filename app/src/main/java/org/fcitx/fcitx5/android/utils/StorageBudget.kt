/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import android.content.Context
import org.fcitx.fcitx5.android.FcitxApplication
import timber.log.Timber
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Storage budget for regenerable data: build caches, crash records and clipboard transfer staging.
 *
 * These directories are not user documents; trimming the oldest files keeps long-term usage bounded
 * when a device is used for months without a reinstall. User data (learning, preferences, hidden
 * words, sync vault) is deliberately NOT touched here.
 */
object StorageBudget {
    private const val TAG = "StorageBudget"
    private val sweeping = AtomicBoolean()

    /** Cache: 256 MiB, crash records: 32 MiB. */
    const val CACHE_QUOTA_BYTES = 256L * 1024L * 1024L
    const val CRASH_RECORDS_QUOTA_BYTES = 32L * 1024L * 1024L

    private data class Bucket(val label: String, val directory: File, val quota: Long)

    private fun buckets(context: Context): List<Bucket> = buildList {
        add(Bucket("cache", context.cacheDir, CACHE_QUOTA_BYTES))
        add(
            Bucket(
                "crash-records",
                File(context.noBackupFilesDir, FcitxApplication.LOCAL_CRASH_RECORDS_DIR),
                CRASH_RECORDS_QUOTA_BYTES
            )
        )
    }

    /** Returns label -> bytes currently used. */
    fun measure(context: Context): Map<String, Long> =
        buckets(context).associate { it.label to sizeOf(it.directory) }

    /**
     * Deletes the oldest files until each bucket is below its quota.
     *
     * Call from a background thread at startup; never from the input path.
     */
    fun enforce(context: Context) {
        buckets(context).forEach { bucket ->
            runCatching {
                val used = sizeOf(bucket.directory)
                if (used <= bucket.quota) return@forEach
                val target = (used - bucket.quota).coerceAtLeast(0L)
                val freed = CacheEviction.free(bucket.directory, target, protectStaging = bucket.label == "cache")
                Timber.i("Storage budget %s: used=%d quota=%d freed=%d", bucket.label, used, bucket.quota, freed)
            }.onFailure { Timber.w(it, "Storage budget failed for %s", bucket.label) }
        }
    }

    private fun sizeOf(directory: File): Long {
        if (!directory.exists()) return 0L
        return directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /** Convenience for the application startup path: enforce without blocking the main thread. */
    @JvmStatic
    fun enforceAsync(context: Context) {
        val appContext = context.applicationContext
        if (!sweeping.compareAndSet(false, true)) return
        runCatching {
            Thread({
                try {
                    runCatching { RetiredDiagnostics.clear(context) }
                        .onFailure { Timber.w(it, "Legacy diagnostics cleanup failed") }
                    runCatching { enforce(appContext) }
                }
                finally { sweeping.set(false) }
            }, "storage-budget").apply {
                isDaemon = true
                start()
            }
        }.onFailure { sweeping.set(false) }
    }
}
