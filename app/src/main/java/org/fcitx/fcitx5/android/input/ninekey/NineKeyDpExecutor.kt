/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory

/**
 * 九键 DP 的专用执行器（第 2 项欠账：DP 全异步化）。
 *
 * 为什么单独一个线程：整句 DP 是「一个数字串 × 最多 16 位段长 × 4 张表」的纯 CPU 循环，
 * 13 位串一次约 300+ 次查表；放在主线程会让每个按键都掉帧。这里只用一个 daemon 线程，
 * 顺序消费，避免多个请求同时抢表缓存/GC 抖动。
 *
 * 语义：
 * - [submit] 立即返回 [Future]；`seq` 由调用方递增分配，用于「新输入作废旧请求」。
 * - [cancelBefore] 取消所有 `seq` 小于给定值的排队/运行中任务，并把该水位记下：
 *   之后即便有更早 seq 的任务被提交（极端乱序），也不会真正执行。
 * - [close] 后 [submit] 抛 [RejectedExecutionException]（调用方按「无结果」处理），
 *   已提交但未执行的任务被丢弃。
 *
 * 所有方法线程安全；[dispatcher] 可直接给 `withContext` / `withTimeoutOrNull` 用。
 */
internal class NineKeyDpExecutor(
    private val threadName: String = DEFAULT_THREAD_NAME,
) {

    private val lock = Any()

    @Volatile
    private var closed = false

    /** 已取消的水位：`seq < cancelledThrough` 的任务一律作废。 */
    @Volatile
    private var cancelledThrough = Int.MIN_VALUE

    /** 未完成的 (seq, future)，用于 [cancelBefore] 与关闭时清理；完成即摘除。 */
    private val pending = ArrayList<Pair<Int, Future<*>>>(8)

    private val executor: ExecutorService = Executors.newSingleThreadExecutor(
        object : ThreadFactory {
            override fun newThread(r: Runnable): Thread =
                Thread(r, threadName).apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY - 1
                }
        }
    )

    /** 供协程侧使用；任务最终仍在上面那条单线程上执行。 */
    val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()

    val isClosed: Boolean get() = closed

    val threadNameForTests: String get() = threadName

    fun <T> submit(seq: Int, block: () -> T): Future<T> {
        synchronized(lock) {
            if (closed) throw RejectedExecutionException("nine-key dp executor is closed")
            val future = executor.submit(
                Callable {
                    if (seq < cancelledThrough) {
                        throw CancellationException("stale nine-key dp request $seq")
                    }
                    block()
                }
            )
            pending.add(seq to future)
            pruneLocked()
            return future
        }
    }

    /**
     * 作废所有 `seq` 小于 [seq] 的请求。
     *
     * 以 [seq] = 0 或负数调用视为 no-op（调用方还没有真正的请求号）。
     */
    fun cancelBefore(seq: Int) {
        if (seq <= 0) return
        val toCancel = ArrayList<Future<*>>(4)
        synchronized(lock) {
            if (seq > cancelledThrough) cancelledThrough = seq
            val iterator = pending.iterator()
            while (iterator.hasNext()) {
                val (taskSeq, future) = iterator.next()
                if (taskSeq < seq) {
                    toCancel += future
                    iterator.remove()
                }
            }
        }
        // 不打断正在跑的纯函数（它没有中断点），只保证结果不再被取用/等待。
        for (future in toCancel) future.cancel(false)
    }

    fun close() {
        val abandon = ArrayList<Future<*>>(pending.size)
        synchronized(lock) {
            if (closed) return
            closed = true
            abandon += pending.map { it.second }
            pending.clear()
        }
        for (future in abandon) future.cancel(false)
        executor.shutdownNow()
    }

    private fun pruneLocked() {
        if (pending.size < 16) return
        val iterator = pending.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().second.isDone) iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_THREAD_NAME = "ninekey-dp"

        /** 进程级单例：键盘的所有 DP 请求共用一条线程。 */
        val shared: NineKeyDpExecutor by lazy { NineKeyDpExecutor() }
    }
}
