/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.DebugBus
import timber.log.Timber

/**
 * 「打开输入法后首次打字要等几秒」的轻量打点。
 *
 * 这里只记录「进程启动 → 引擎构造 → 引擎就绪 → 第一次显示键盘 → 第一次按键」这条链路上的
 * 阶段与毫秒差，用来回答一个问题：首键的延迟到底来自引擎启动（libime 加载词表）还是九键/26 键
 * 词表分片，还是键盘自己的第一帧。
 *
 * 开销控制（与 [NineKeyPerf] 同一个思路）：只有 [enabled] 为 true 时才取时间、记 [DebugBus]、
 * 打 Timber；release 构建里 [enabled] 默认 false，调用点只多一次 volatile 读和一次字符串比较，
 * 不做格式化、不做 IO。
 *
 * 纯 JVM 可测：时间源通过 [StartupTimeline] 注入，因此单测不需要 Android 的 `SystemClock`。
 */
internal class StartupTimeline(
    private val nowMs: () -> Long,
    private val startedAtMs: Long = nowMs(),
) {

    private val stages = ArrayList<Pair<String, Long>>(16)

    /** 记录 [stage]，返回它相对起点的时间差（毫秒）。同一阶段可重复记录（用于对照重试）。 */
    fun mark(stage: String): Long {
        val elapsed = nowMs() - startedAtMs
        stages += stage to elapsed
        return elapsed
    }

    fun stages(): List<String> = stages.map { it.first }

    fun elapsedOf(stage: String): Long? = stages.lastOrNull { it.first == stage }?.second

    fun snapshot(): List<Pair<String, Long>> = ArrayList(stages)

    fun isEmpty(): Boolean = stages.isEmpty()

    fun clear() = stages.clear()
}

internal object StartupTrace {

    const val TAG = "startup.trace"

    /** 由 `FcitxApplication` 按 `BuildConfig.DEBUG` 打开；release 里保持 false。 */
    @Volatile
    var enabled: Boolean = false

    /** 已经用 [markOnce] 记过的阶段名。每个阶段各自只记一次，互不影响。 */
    private val onceStages = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var timeline: StartupTimeline? = null

    private fun timelineOrCreate(): StartupTimeline =
        timeline ?: synchronized(this) {
            timeline ?: StartupTimeline(nowMs = { System.nanoTime() / 1_000_000L }).also { timeline = it }
        }

    /** 重置到「现在」作为起点；进程启动时调用一次即可，重复调用会丢历史。 */
    fun restart() {
        synchronized(this) { timeline = StartupTimeline(nowMs = { System.nanoTime() / 1_000_000L }) }
    }

    fun mark(stage: String) {
        if (!enabled) return
        val elapsed = timelineOrCreate().mark(stage)
        val line = "startup-trace stage=$stage elapsedMs=$elapsed"
        DebugBus.record(DebugBus.Level.INFO, TAG, line)
        Timber.i(line)
    }

    /**
     * 只记录第一次出现的 [stage]。用于「第一次显示键盘」「第一次按键」这类每个进程只关心一次、
     * 但它会被反复触发的点，避免日志被刷屏。
     */
    fun markOnce(stage: String) {
        if (!enabled) return
        if (!onceStages.add(stage)) return
        mark(stage)
    }

    fun elapsedOf(stage: String): Long? = timeline?.elapsedOf(stage)

    fun stages(): List<String> = timeline?.stages().orEmpty()

    fun resetForTesting() {
        synchronized(this) {
            timeline = null
            onceStages.clear()
        }
    }
}
