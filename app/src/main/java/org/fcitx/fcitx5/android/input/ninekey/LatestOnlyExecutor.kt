/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * G76 ①：九键后台 DP 的「最新优先」执行器。
 *
 * 快打时每个按键都提交一次 DP（16 位串一次 64–87ms）。原来的单线程 FIFO 会把每一串都排上队、
 * 每一串都算完，用户看到的是「候选晚到 1–3 键」。这里只保留**一个待执行槽**：
 *
 * - 后提交的任务顶掉还没开始的旧任务 —— 被顶掉的任务一次都不会执行；
 * - 同一个 key 的重复提交直接去重（不再占用槽位，也不推进序号）；
 * - 任务块拿到自己的 `seq`，开始前先用 [isLatest] 复查，过期直接 return，不再白算一遍；
 * - 已经在跑的任务无法打断（DP 是纯函数、没有取消点），但结果回写时调用方还要过
 *   `NineKeyAsyncPlanGuard`（seq + 串未变 + 词表代次），陈旧结果不会贴到候选条上。
 *
 * 每个 key 对应一个调用方自己的「槽」：键盘给分段计划与整句 DP 各用一条执行器，互不顶替。
 *
 * [dispatch] 可注入（单测用手动执行器驱动），默认自带一条 daemon 单线程。所有状态都在
 * [lock] 下；[block] 在锁外执行，避免几十毫秒的 DP 卡住按键线程。
 */
internal class LatestOnlyExecutor(
    private val threadName: String = DEFAULT_THREAD_NAME,
    dispatch: ((Runnable) -> Unit)? = null,
    private val onError: ((Throwable) -> Unit)? = null,
) {

    /** [submit] 的受理凭据；[seq] 用于 [isLatest] 复查与回写闸门。 */
    data class Ticket(val seq: Int, val deduped: Boolean)

    private class Job(val key: String, val seq: Int, val block: (Int) -> Unit)

    private val lock = Any()

    private var closed = false

    /** 最近一次真正受理的请求序号；被去重的重复提交不推进它。 */
    private var lastSeq = 0

    /** 至多一个待执行任务；新提交直接把它顶掉。 */
    private var pending: Job? = null
    private var runningKey: String? = null
    private var runningSeq = 0
    private var workerScheduled = false

    private val executorService: ExecutorService? =
        if (dispatch == null) {
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, threadName).apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY - 1
                }
            }
        } else {
            null
        }

    private val dispatchTo: (Runnable) -> Unit =
        dispatch ?: { runnable -> executorService?.execute(runnable) }

    private val worker = Runnable { drain() }

    /**
     * 受理一次提交。
     *
     * @return 受理凭据；[Ticket.deduped] 为 true 表示同一 key 已经在待执行/执行中，没有新任务；
     * 执行器已关闭时返回 null（键盘不会走到，单测用来验证关闭语义）。
     */
    fun submit(key: String, block: (Int) -> Unit): Ticket? {
        synchronized(lock) {
            if (closed) return null
            val waiting = pending
            if (waiting != null && waiting.key == key) {
                return Ticket(waiting.seq, deduped = true)
            }
            // 正在跑的同一 key 只在「之后没有任何新提交」时才算重复：否则那是退格后又打回来的
            // 新请求，必须拿到新序号，旧任务的结果会被闸门丢掉。
            if (runningKey == key && runningSeq == lastSeq) {
                return Ticket(runningSeq, deduped = true)
            }
            val seq = ++lastSeq
            pending = Job(key, seq, block)
            if (!workerScheduled) {
                workerScheduled = true
                try {
                    dispatchTo(worker)
                } catch (t: Throwable) {
                    workerScheduled = false
                    pending = null
                    onError?.invoke(t)
                    return null
                }
            }
            return Ticket(seq, deduped = false)
        }
    }

    /** 任务块入口复查：这个 [seq] 是否仍是最近一次受理的请求。 */
    fun isLatest(seq: Int): Boolean = synchronized(lock) { seq > 0 && seq == lastSeq }

    /** 最近一次受理的请求序号，用于回写闸门的 `currentSeq`。 */
    val latestSeq: Int get() = synchronized(lock) { lastSeq }

    val isClosed: Boolean get() = synchronized(lock) { closed }

    fun close() {
        val service = synchronized(lock) {
            if (closed) return
            closed = true
            pending = null
            workerScheduled = false
            executorService
        }
        service?.shutdownNow()
    }

    private fun drain() {
        while (true) {
            var job: Job? = null
            var stop = false
            synchronized(lock) {
                val next = pending
                pending = null
                if (next == null) {
                    // 槽空了：先撤掉调度标记，之后的新提交会重新派发。
                    workerScheduled = false
                    stop = true
                } else if (next.seq != lastSeq) {
                    // 防御：pending 正常总是最新一次提交；万一被更新的提交越过，也绝不白算。
                } else {
                    job = next
                    runningKey = next.key
                    runningSeq = next.seq
                }
            }
            if (stop) return
            val current = job ?: continue
            try {
                current.block(current.seq)
            } catch (t: Throwable) {
                // 后台任务异常不能让这条线程死掉，否则之后的按键永远没有结果。
                onError?.invoke(t)
            } finally {
                synchronized(lock) {
                    if (runningSeq == current.seq) {
                        runningKey = null
                        runningSeq = 0
                    }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_THREAD_NAME = "ninekey-dp"
    }
}
