// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.app.ActivityManager
import android.content.Context

/** Qwen initialization peaked around 2 GiB on arm64. Leave headroom for the active editor. */
internal object VoiceMemoryGuard {
    // The packaged ONNX weights alone occupy >900 MiB. Do not start another
    // cold allocation below that floor plus working space. Unknown is distinct
    // from a positive OS low-memory signal and does not disable dictation.
    fun canLoad(headroomMiB: Long?) = headroomMiB == null || headroomMiB >= 1024L
    fun conserve(headroomMiB: Long?) = headroomMiB == null || headroomMiB < 2048L

    fun headroom(context: Context): Long? = runCatching {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return null
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        when {
            info.lowMemory -> 0L
            info.availMem <= 0L -> null
            else -> (info.availMem - info.threshold.coerceAtLeast(0L)).coerceAtLeast(0L) shr 20
        }
    }.getOrNull()

    fun allowPunctuation(lowRam: Boolean, availableMiB: Long, maxHeapMiB: Long) =
        !lowRam && availableMiB >= 3072 && maxHeapMiB >= 256

    fun mayPreload(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        allowPunctuation(manager.isLowRamDevice || info.lowMemory,
            (info.availMem - info.threshold) shr 20, Runtime.getRuntime().maxMemory() shr 20)
    }.getOrDefault(false)
}
