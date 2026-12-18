/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import android.os.SystemClock
import timber.log.Timber

/**
 * 只在超过预算时才记一条日志的阶段计时。
 *
 * 用于回答「切深色/省电后键盘要多久才变」这类只能真机感知的问题：
 * 正常帧不刷屏，超预算时在应用内「日志」里能看到具体阶段和毫秒数。
 */
internal object UiTiming {

    inline fun <T> measure(name: String, budgetMs: Long, block: () -> T): T {
        val start = SystemClock.uptimeMillis()
        try {
            return block()
        } finally {
            val ms = SystemClock.uptimeMillis() - start
            if (ms > budgetMs) Timber.d("%s took %dms (budget %dms)", name, ms, budgetMs)
        }
    }

    /**
     * 跨异步边界的阶段计时：起点由调用方在更早的地方取（单位与 [SystemClock.elapsedRealtime]
     * 一致），用于「`onStartInputView` 入口 → 主线程 post 里真正开始干活」这类没法用一个
     * lambda 包住的跨度。同样只在超预算时记一条日志，日志格式与 [measure] 保持一致。
     */
    fun logSinceElapsed(name: String, budgetMs: Long, startedAtElapsedRealtime: Long) {
        val ms = SystemClock.elapsedRealtime() - startedAtElapsedRealtime
        if (ms > budgetMs) Timber.d("%s took %dms (budget %dms)", name, ms, budgetMs)
    }
}
