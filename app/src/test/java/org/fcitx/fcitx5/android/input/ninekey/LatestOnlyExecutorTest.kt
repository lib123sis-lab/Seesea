/*
 * Copyright (C) 2025 The Fcitx5 for Android Authors. All Rights Reserved.
 *
 * G76 ①：九键后台 DP 的「最新优先」执行器语义。
 *
 * 快打时每按一个键都会提交一次 DP（16 位串一次 64–87ms）。FIFO 会把每一串都算完，用户看到的
 * 候选落后 1–3 键；这里验证三件事：只有最后提交的串真的执行、同串不做重复计算、任务开始前
 * 复查过期的任务不会算完再丢结果。
 *
 * 纯 JVM 测试：用手动 dispatch 驱动，不做任何计时断言。
 */

package org.fcitx.fcitx5.android.input.ninekey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LatestOnlyExecutorTest {

    private val dispatched = mutableListOf<Runnable>()

    private fun newExecutor(onError: ((Throwable) -> Unit)? = null): LatestOnlyExecutor =
        LatestOnlyExecutor(dispatch = { dispatched += it }, onError = onError)

    /** 模拟单线程：按派发顺序跑完所有 worker，跑的过程中新提交的 worker 也一并跑掉。 */
    private fun runAll() {
        while (dispatched.isNotEmpty()) dispatched.removeAt(0).run()
    }

    @Test
    fun onlyTheLastSubmittedKeyRuns() {
        val executor = newExecutor()
        val ran = mutableListOf<String>()
        listOf("1", "12", "123").forEach { key ->
            executor.submit(key) { ran += key }
        }
        // 只派发了一个 worker：后两次提交顶掉待执行槽，不会各占一次调度。
        assertEquals(1, dispatched.size)

        runAll()
        assertEquals(listOf("123"), ran)
    }

    @Test
    fun sameKeyWhilePendingIsDeduplicated() {
        val executor = newExecutor()
        val ran = mutableListOf<String>()

        val first = executor.submit("12") { ran += "first" }!!
        val second = executor.submit("12") { ran += "second" }!!

        assertFalse(first.deduped)
        assertTrue(second.deduped)
        assertEquals(first.seq, second.seq)

        runAll()
        assertEquals(listOf("first"), ran)

        // 算完之后再打回同一个串是新的请求（退格一位又打回来），不能再去重。
        val third = executor.submit("12") { ran += "third" }!!
        assertFalse(third.deduped)
        runAll()
        assertEquals(listOf("first", "third"), ran)
    }

    @Test
    fun jobSupersededWhileRunningSeesItselfAsStale() {
        val executor = newExecutor()
        val published = mutableListOf<String>()

        executor.submit("1") { seq ->
            // 用户在这个任务开始后又按了一键。
            executor.submit("12") { innerSeq ->
                if (executor.isLatest(innerSeq)) published += "12"
            }
            // 入口复查：过期任务不下算、不回写。
            if (executor.isLatest(seq)) published += "1"
        }
        runAll()

        assertEquals(listOf("12"), published)
        assertEquals(2, executor.latestSeq)
    }

    @Test
    fun latestSeqTracksAcceptedRequests() {
        val executor = newExecutor()
        executor.submit("1") {}
        executor.submit("12") {}
        assertEquals(2, executor.latestSeq)
        assertTrue(executor.isLatest(2))
        assertFalse(executor.isLatest(1))
        assertFalse(executor.isLatest(0))
    }

    @Test
    fun closeRejectsFurtherSubmissions() {
        val executor = newExecutor()
        val ran = mutableListOf<String>()
        executor.submit("1") { ran += "1" }
        executor.close()

        assertTrue(executor.isClosed)
        assertNull(executor.submit("2") { ran += "2" })
        runAll()
        assertEquals(emptyList<String>(), ran)
    }

    @Test
    fun failingJobDoesNotKillTheWorker() {
        var errors = 0
        val executor = newExecutor(onError = { errors++ })
        val ran = mutableListOf<String>()

        executor.submit("1") { throw IllegalStateException("dp blew up") }
        runAll()
        assertEquals(1, errors)

        // 出错之后线程还要能接下一键，否则键盘永远没有候选。
        executor.submit("2") { ran += "2" }
        runAll()
        assertEquals(listOf("2"), ran)
    }
}
