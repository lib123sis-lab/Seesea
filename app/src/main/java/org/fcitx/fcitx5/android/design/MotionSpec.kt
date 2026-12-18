/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.design

import android.app.ActivityManager
import android.content.Context
import android.provider.Settings
import androidx.annotation.VisibleForTesting
import org.fcitx.fcitx5.android.data.prefs.AppPrefs

/**
 * AES-3: one policy for every non-essential animation (window enter/exit, candidate expand,
 * character reactions). Call sites ask for a duration instead of hardcoding 120/180/240 ms, so
 * the in-app "disable animation" switch and the system animation scale both degrade the same
 * way.
 *
 * Scenes owned by other modules (clipboard panel, voice window) are migrated incrementally;
 * [reduceMotion] is still safe to consult from them.
 */
object MotionSpec {

    /** System animator scale below which animations are considered disabled. */
    private const val SCALE_DISABLED = 0f

    /**
     * F5: low-RAM devices keep the IME usable by dropping decorative motion. The candidate strip
     * and the expanded window both go through [reduceMotion], so one gate covers every
     * non-essential animation without adding another settings switch.
     *
     * Cached because [reduceMotion] is called from view code on every expand/collapse; the value
     * cannot change while the IME process is alive.
     */
    @Volatile
    private var lowRamCached: Boolean? = null

    fun reduceMotion(context: Context): Boolean = reduced(
        preference = AppPrefs.getInstance().advanced.disableAnimation.getValue(),
        systemScale = systemScale(context),
        lowRam = isLowRamDevice(context)
    )

    /** Duration after applying the reduced-motion policy. */
    fun duration(context: Context, baseMs: Long): Long = if (reduceMotion(context)) 0L else baseMs

    /** Duration for low-power mode, capping the base value instead of removing feedback. */
    fun lowPowerDuration(context: Context, baseMs: Long): Long =
        if (reduceMotion(context)) 0L else minOf(baseMs, DesignTokens.Motion.fastMs)

    /** True when only compressible (non-essential) animation should be skipped. */
    fun allowDecorativeMotion(context: Context): Boolean = !reduceMotion(context)

    fun pressMs(context: Context) = duration(context, DesignTokens.Motion.pressMs)
    fun fastMs(context: Context) = duration(context, DesignTokens.Motion.fastMs)
    fun normalMs(context: Context) = duration(context, DesignTokens.Motion.normalMs)
    fun slowMs(context: Context) = duration(context, DesignTokens.Motion.slowMs)
    fun dialogMs(context: Context) = duration(context, DesignTokens.Motion.dialogMs)

    @VisibleForTesting
    internal fun reduced(preference: Boolean, systemScale: Float): Boolean =
        reduced(preference, systemScale, lowRam = false)

    /** F5: same policy with the low-RAM decision injected so it is JVM-testable. */
    @VisibleForTesting
    internal fun reduced(preference: Boolean, systemScale: Float, lowRam: Boolean): Boolean =
        preference || lowRam || systemScale == SCALE_DISABLED

    private fun isLowRamDevice(context: Context): Boolean {
        lowRamCached?.let { return it }
        return runCatching {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            manager.isLowRamDevice
        }.getOrDefault(false).also { lowRamCached = it }
    }

    private fun systemScale(context: Context): Float = if (android.os.Build.VERSION.SDK_INT >= 26) {
        // Read Android’s cached animator state instead of querying Settings for each key down/up.
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) 1f else 0f
    } else Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f
    )
}
