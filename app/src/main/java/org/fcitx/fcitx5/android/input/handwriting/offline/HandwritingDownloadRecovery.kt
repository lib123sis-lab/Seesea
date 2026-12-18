// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import android.content.Context
import java.io.FileNotFoundException

/**
 * 手写模型下载失败的记录与重试判定。
 *
 * 手写模型约 43 MiB，未随 APK 分发时用户第一次打开手写面板就会失败。旧实现只把异常打给
 * Timber 并在候选栏显示一句「识别失败」，用户既不知道要下载、也看不到上次失败的原因。
 * 这里把「需要下载」「失败原因」「可重试」收敛成纯逻辑 + 一条持久记录：
 *
 * - 设置页读取 [lastFailure] 作为行摘要，提示「点按重试」；
 * - 下载失败时记录分类后的原因（[recordFailure]），成功安装后清除；
 * - 手写面板捕获到模型缺失时调用 [shouldOfferDownload] 直接给下载入口。
 */
object HandwritingDownloadRecovery {
    private const val FILE = "handwriting-download"
    const val TARGET_BASE = "base"
    const val TARGET_HIGH_PRECISION = "hi"

    data class Failure(val reason: String, val atMillis: Long)

    fun lastFailure(context: Context, target: String = TARGET_BASE): Failure? {
        val prefs = preferences(context)
        val reason = prefs.getString(keyReason(target), null)?.takeIf { it.isNotBlank() } ?: return null
        return Failure(reason, prefs.getLong(keyAt(target), 0L))
    }

    fun recordFailure(context: Context, reason: String, target: String = TARGET_BASE) {
        val text = reason.trim().take(200).ifBlank { "unknown" }
        preferences(context).edit()
            .putString(keyReason(target), text)
            .putLong(keyAt(target), System.currentTimeMillis())
            .commit()
    }

    fun clearFailure(context: Context, target: String = TARGET_BASE) {
        preferences(context).edit().remove(keyReason(target)).remove(keyAt(target)).apply()
    }

    /** 模型不可用（未内置且未下载）时，入口必须先给下载提示。 */
    fun needsDownload(ready: Boolean): Boolean = !ready

    /** 模型文件缺失：下载入口对用户来说才是有效动作。 */
    fun isModelMissing(error: Throwable?): Boolean =
        error is FileNotFoundException ||
            error?.message?.contains("download the handwriting model", ignoreCase = true) == true

    /**
     * 失败后是否应展示「下载」入口：模型压根没准备好，或本次异常就是模型文件缺失。
     * 其它异常（OOM、识别失败）只在候选栏提示，避免把用户误导向重复下载。
     */
    fun shouldOfferDownload(ready: Boolean, error: Throwable?): Boolean =
        needsDownload(ready) || isModelMissing(error)

    private fun keyReason(target: String) = "last-failure-reason-$target"

    private fun keyAt(target: String) = "last-failure-at-$target"

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
