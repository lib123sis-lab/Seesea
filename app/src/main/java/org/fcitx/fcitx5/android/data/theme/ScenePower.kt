// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.os.BatteryManager
import android.os.SystemClock
import androidx.annotation.MainThread

/** Shared by visible scenes. No receiver, timer, or work while scenes are hidden. */
internal object ScenePower {
    private var sampleAfter = 0L
    private var low = false
    private var thermalAfter = 0L
    private var warm = false

    @MainThread
    fun constrained(context: Context): Boolean {
        if (lowBattery(context)) return true
        if (android.os.Build.VERSION.SDK_INT < 29) return false
        val now = SystemClock.elapsedRealtime()
        if (now >= thermalAfter) {
            thermalAfter = now + 2000L
            warm = runCatching {
                val power = context.getSystemService(android.os.PowerManager::class.java)
                power.currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE
            }.getOrDefault(false)
        }
        return warm
    }

    @MainThread
    fun waveformIntervalMs(context: Context) = SceneFramePolicy.waveformIntervalMs(constrained(context))

    @MainThread
    private fun lowBattery(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now >= sampleAfter) {
            sampleAfter = now + 60_000L
            low = runCatching {
                val battery = context.getSystemService(BatteryManager::class.java)
                val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                SceneFramePolicy.lowBattery(percent, battery.isCharging)
            }.getOrDefault(false)
        }
        return low
    }
}
