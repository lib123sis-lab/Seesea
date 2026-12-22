/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.core.runtime.ModelResidency

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.BuildConfig

object AdaptiveInputPolicy {
    @Volatile
    var powerSave = false
        private set
    @Volatile private var lowRam = false
    val canPrewarm: Boolean get() = !lowRam && !powerSave &&
        ModelResidency.mayPrewarm(android.os.SystemClock.elapsedRealtime())
    @Volatile private var recognitionMs = 0L
    @Volatile private var userHandwritingPauseMs = 1100L

    val handwritingPauseMs: Long
        get() = maxOf(userHandwritingPauseMs, if (powerSave) 1100L else 700L, recognitionMs.coerceAtMost(1400L))
    val partialUpdateMs: Long
        get() = if (powerSave || lowRam) 350L else 150L
    val idleDelayMs: Long
        get() = if (powerSave || lowRam) 5000L else 15000L

    fun recordRecognitionCost(ms: Long) {
        recognitionMs = if (recognitionMs == 0L) ms else (recognitionMs * 3 + ms) / 4
    }

    fun init(context: Context) {
        val ctx = context.applicationContext
        userHandwritingPauseMs = ctx.getSharedPreferences("input-tools", Context.MODE_PRIVATE).getLong("handwriting-pause-ms", 1100L).coerceIn(700L, 3000L)
        val power = ctx.getSystemService(PowerManager::class.java)
        lowRam = ctx.getSystemService(ActivityManager::class.java).isLowRamDevice
        fun update() {
            powerSave = power.isPowerSaveMode || (android.os.Build.VERSION.SDK_INT >= 29 &&
                power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE)
            if (powerSave) ModelResidency.trim()
            if (BuildConfig.DEBUG) {
                Log.d("AdaptiveInputPolicy", "powerSave=$powerSave lowRam=$lowRam handDelay=$handwritingPauseMs partialDelay=$partialUpdateMs idleDelay=$idleDelayMs")
            }
        }
        update()
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            runCatching { power.addThermalStatusListener { update() } }
        }
        ContextCompat.registerReceiver(ctx, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = update()
        }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
    }
}
