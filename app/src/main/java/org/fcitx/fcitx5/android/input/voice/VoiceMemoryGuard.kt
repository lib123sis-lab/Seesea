/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.input.voice

import android.app.ActivityManager
import android.content.Context
import timber.log.Timber

/**
 * 语音面板的内存闸门。
 *
 * 用户反馈（m12267 / m12409）：点开语音会「闪退」，且崩溃日志里没有 Java 栈——典型是进程被
 * LMK/OOM 杀掉（高精度模型 ≈161MB + 神经标点 ≈75MB + 识别器 + 输入法词库/语言模型同住一个进程）。
 * 这里只做保守决策：内存紧张时退回 25MB 基础模型、跳过神经标点预热；任何读不到的数字按「紧张」处理。
 */
internal object VoiceMemoryGuard {

    /** 低于该可用内存时不加载高精度包（161MB 常驻 + natives 峰值）。 */
    private const val COMPACT_MODEL_AVAILABLE_BYTES = 900L * 1024 * 1024

    /** 低于该可用内存时不预热神经标点（75MB，且只影响标点质量）。 */
    private const val PUNCTUATION_AVAILABLE_BYTES = 1_200L * 1024 * 1024

    /** 单进程堆上限偏小时同样按紧张处理（部分 ROM 只给 192–256MB）。 */
    private const val SMALL_HEAP_BYTES = 256L * 1024 * 1024

    data class Decision(
        val useCompactModel: Boolean,
        val preloadPunctuation: Boolean,
        val reason: String,
    )

    fun decide(
        lowRamDevice: Boolean,
        availableBytes: Long,
        maxHeapBytes: Long,
        highPrecisionInstalled: Boolean,
    ): Decision {
        val compact = highPrecisionInstalled &&
            (lowRamDevice ||
                availableBytes <= 0L ||
                availableBytes < COMPACT_MODEL_AVAILABLE_BYTES ||
                maxHeapBytes in 1 until SMALL_HEAP_BYTES)
        val preload = !lowRamDevice &&
            availableBytes >= PUNCTUATION_AVAILABLE_BYTES &&
            maxHeapBytes >= SMALL_HEAP_BYTES
        val reason = when {
            compact && !preload -> "compact-model-no-punctuation"
            compact -> "compact-model"
            !preload -> "full-model-no-punctuation"
            else -> "full"
        }
        return Decision(compact, preload, reason)
    }

    fun snapshot(context: Context): Decision = runCatching {
        val app = context.applicationContext
        val activity = app.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        activity?.getMemoryInfo(info)
        val maxHeap = Runtime.getRuntime().maxMemory()
        val decision = decide(
            lowRamDevice = activity?.isLowRamDevice == true || info.lowMemory,
            availableBytes = info.availMem,
            maxHeapBytes = maxHeap,
            highPrecisionInstalled = SherpaVoiceModels.isAvailable(app, SherpaVoiceModels.CHINESE_HQ),
        )
        Timber.i(
            "voice memory: %s avail=%dMB heap=%dMB",
            decision.reason, info.availMem / (1024 * 1024), maxHeap / (1024 * 1024),
        )
        decision
    }.getOrElse {
        Timber.w(it, "voice memory: probe failed, assume compact")
        Decision(useCompactModel = true, preloadPunctuation = false, reason = "probe-failed")
    }
}
