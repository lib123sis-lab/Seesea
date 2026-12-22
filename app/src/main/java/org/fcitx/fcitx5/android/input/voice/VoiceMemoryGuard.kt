// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.app.ActivityManager
import android.content.Context

/** Qwen initialization peaked around 2 GiB on arm64. Leave headroom for the active editor. */
internal object VoiceMemoryGuard {
    fun allowPunctuation(lowRam: Boolean, availableMiB: Long, maxHeapMiB: Long) =
        !lowRam && availableMiB >= 3072 && maxHeapMiB >= 256

    fun mayPreload(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        allowPunctuation(manager.isLowRamDevice || info.lowMemory,
            (info.availMem - info.threshold) shr 20, Runtime.getRuntime().maxMemory() shr 20)
    }.getOrDefault(false)
}
