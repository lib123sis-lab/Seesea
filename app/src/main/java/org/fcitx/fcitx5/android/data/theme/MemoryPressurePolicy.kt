// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock

/**
 * 115: gate for "the device is about to be killed" memory pressure.
 *
 * Power saving already stretches and skips animations, but it is a battery signal, not a memory
 * one. Character animation sheets are 2 MiB each once decoded, so an animation that starts while
 * the process is already at the edge can be the allocation that gets the IME killed mid-sentence.
 * The check is cheap but not free, so results are cached for [CHECK_INTERVAL_MS]: losing low-memory
 * state for two seconds is harmless, polling `ActivityManager` on every animation frame is not.
 */
object MemoryPressurePolicy {

    private const val CHECK_INTERVAL_MS = 2_000L

    /** Below roughly 1/16 of total RAM the system itself is already in the low-memory band. */
    private const val CRITICAL_TOTAL_FRACTION = 16L

    @Volatile
    private var checkedAt = 0L

    @Volatile
    private var extreme = false

    fun isExtremeLowMemory(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - checkedAt < CHECK_INTERVAL_MS) return extreme
        val manager = context.applicationContext.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        extreme = isExtreme(
            systemLowMemory = info.lowMemory,
            availableBytes = info.availMem,
            totalBytes = info.totalMem
        )
        checkedAt = now
        return extreme
    }

    /**
     * Pure predicate, split out so it can be unit tested without an `ActivityManager`.
     *
     * `lowMemory` is Android's own "the system is already reclaiming" flag and is the strongest
     * signal. The byte threshold covers devices that flip the flag late; when the total is unknown
     * (older emulators) only the explicit flag is trusted.
     */
    fun isExtreme(systemLowMemory: Boolean, availableBytes: Long, totalBytes: Long): Boolean {
        if (systemLowMemory) return true
        if (totalBytes <= 0L) return false
        val threshold = totalBytes / CRITICAL_TOTAL_FRACTION
        return availableBytes in 1 until threshold
    }

    /** Lets a memory-trim callback re-evaluate on the next animation frame instead of in 2 s. */
    fun invalidate() {
        checkedAt = 0L
    }
}
