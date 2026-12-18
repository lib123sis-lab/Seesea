/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.perf

import android.app.ActivityManager
import android.content.Context
import timber.log.Timber

/**
 * G62: process-wide memory profile.
 *
 * [init] runs once at the end of `FcitxApplication.onCreate`, reads the platform
 * [ActivityManager.MemoryInfo] snapshot and stores the resulting [MemoryTier]. Callers read
 * the tier through [tier] and the derived numbers through [tuning].
 *
 * The default is [MemoryTier.FULL] so that a process that never calls [init] (unit tests,
 * early instrumentation, a failed read) behaves exactly like the pre-G62 build. Every platform
 * call is wrapped in [runCatching]: memory probing must never be able to break startup.
 */
object MemoryProfile {

    @Volatile
    private var tier = MemoryTier.FULL

    /** Read the device memory snapshot and latch the tier. Safe to call more than once. */
    fun init(context: Context) {
        val decided = runCatching {
            val activityManager =
                context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(info)
            MemoryTierPolicy.decide(
                totalMemBytes = info.totalMem,
                isLowRamDevice = activityManager.isLowRamDevice,
                lowMemory = info.lowMemory,
            )
        }.getOrElse { error ->
            Timber.w(error, "MemoryProfile: memory probe failed, keeping FULL tier")
            MemoryTier.FULL
        }
        tier = decided
        Timber.i(
            "MemoryProfile tier=%s candidateCap=%d",
            decided,
            MemoryTierPolicy.tuningFor(decided).candidateCap,
        )
    }

    /** Current device tier; [MemoryTier.FULL] until [init] completes. */
    fun tier(): MemoryTier = tier

    /** Tuning values for the current tier. */
    fun tuning(): Tuning = MemoryTierPolicy.tuningFor(tier)
}
