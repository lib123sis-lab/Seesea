/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * 第 2 项欠账：九键 DP 异步化（[NineKeyDpExecutor] + [NineKeyDpWiring.sentencesAsync]）。
 *
 * 核心不变量是「异步必须与同步逐条一致」：同一个输入、同一张表，走线程只改变耗时，
 * 不改变顺序/去重/剪枝。其余用例覆盖超时、异常、关闭、取消、并发与 scratch 复用。
 */
class NineKeyDpAsyncTest {

    private val full = NineKeyFull.parse(
        listOf(
            "5468426842674=今天天气|jin'tian'tian'qi",
            "5468426=今天|jin'tian",
            "842674=天气|tian'qi",
            "9694264244326=我想吃饭|wo'xiang'chi'fan",
            "9694264=我想|wo'xiang",
            "4264=吃饭|chi'fan",
            "64426744543=你好世界|ni'hao'shi'jie",
            "546926244743663=今晚吃什么|jin'wan'chi'shen'me",
            "2874443654543=不是很理解|bu'shi'hen'li'jie",
            "94264=想|xiang",
            "5468=奇偶|ji'ou",
            "54543=理解|li'jie",
        ).asSequence()
    )

    private val index = NineKeyTable.of(
        listOf(
            "5468426" to "今天天气",
            "5468" to "奇偶",
            "54543" to "理解",
        ).asSequence()
    )

    private val snapshot = NineKeyLexicon.Snapshot(
        NineKeyTable.EMPTY,
        index,
        NineKeyTable.EMPTY,
        NineKeyTable.EMPTY,
        full,
        NineKeyAll.EMPTY,
    )

    private val emptySnapshot = NineKeyLexicon.Snapshot(
        NineKeyTable.EMPTY,
        NineKeyTable.EMPTY,
        NineKeyTable.EMPTY,
        NineKeyTable.EMPTY,
        NineKeyFull.EMPTY,
        NineKeyAll.EMPTY,
    )

    /** 简拼段：只有表里写出的缩写能命中，其余返回空（与键盘侧一致：不做模糊）。 */
    private val abbrev: (String) -> List<String> = { letters ->
        when (letters) {
            "wo" -> listOf("我")
            "buxianglijie" -> listOf("不想理解")
            "shuchu" -> listOf("输出")
            "houxuan" -> listOf("候选")
            else -> emptyList()
        }
    }

    /** `94264 -> 想` 这类单字源，用于覆盖 CHARS 路径。 */
    private val chars: (String) -> List<String> = { code ->
        when (code) {
            "94264" -> listOf("想")
            "4264" -> listOf("吃", "饭")
            "5468" -> listOf("奇", "偶")
            else -> emptyList()
        }
    }

    private val digitInputs = listOf(
        "5468426842674",
        "5468426",
        "842674",
        "9694264244326",
        "64426744543",
        "94393426482",
        "94264",
        "22",
        "2874443654543",
        "546926244743663",
        "5468",
        "54543",
        "4264",
        "9694264",
        "54684268",
        "546842684",
        "9898",
        "5468 426842674",
        "5468426,842674",
        "54684268426745468",
    )

    private val mixedInputs = listOf(
        "5468426wo",
        "wo5468426",
        "buxianglijie",
        "5468426842674buxianglijie",
        "houxuan5468426",
        "shuchu9694264244326",
        "5468426 shuchu",
    )

    @Test
    fun asyncMatchesSyncOnEveryDigitInput() = runBlocking {
        for (raw in digitInputs) {
            val expected = NineKeyDpWiring.sentences(raw, snapshot, chars, abbrev).sentences
            val actual = NineKeyDpWiring.sentencesAsync(raw, snapshot, chars, abbrev)
            assertEquals("raw=$raw", expected, actual)
        }
    }

    @Test
    fun asyncMatchesSyncOnMixedRuns() = runBlocking {
        for (raw in mixedInputs) {
            val expected = NineKeyDpWiring.sentences(raw, snapshot, chars, abbrev).sentences
            val actual = NineKeyDpWiring.sentencesAsync(raw, snapshot, chars, abbrev)
            assertEquals("raw=$raw", expected, actual)
        }
    }

    @Test
    fun asyncMatchesSyncWhenDisabled() = runBlocking {
        val expected = NineKeyDpWiring.sentences("5468426842674", snapshot, enabled = false)
        assertTrue(expected.sentences.isEmpty())
        assertEquals(expected.skip, NineKeyDpWiring.Skip.DISABLED)
        assertEquals(
            expected.sentences,
            NineKeyDpWiring.sentencesAsync("5468426842674", snapshot, enabled = false),
        )
    }

    @Test
    fun asyncMatchesSyncOnBlankInput() = runBlocking {
        for (raw in listOf("", "   ", "-", "，。")) {
            assertEquals(
                NineKeyDpWiring.sentences(raw, snapshot, chars, abbrev).sentences,
                NineKeyDpWiring.sentencesAsync(raw, snapshot, chars, abbrev),
            )
        }
    }

    @Test
    fun asyncMatchesSyncWhenTheDigitRunExceedsTheSyncLimit() = runBlocking {
        val raw = "5".repeat(NineKeyDpWiring.MAX_DIGITS_SYNC + 1)
        val expected = NineKeyDpWiring.sentences(raw, snapshot, chars, abbrev)
        assertEquals(NineKeyDpWiring.Skip.TOO_LONG, expected.skip)
        assertEquals(expected.sentences, NineKeyDpWiring.sentencesAsync(raw, snapshot, chars, abbrev))
    }

    @Test
    fun asyncMatchesSyncWhenTheLexiconIsMissing() = runBlocking {
        val expected = NineKeyDpWiring.sentences("5468426", null, chars, abbrev)
        assertEquals(NineKeyDpWiring.Skip.NO_TABLE, expected.skip)
        assertEquals(expected.sentences, NineKeyDpWiring.sentencesAsync("5468426", null, chars, abbrev))
    }

    @Test
    fun timeoutReturnsEmptyWithoutKillingLaterCalls() = runBlocking {
        val executor = NineKeyDpExecutor("ninekey-dp-test-timeout")
        try {
            // 占住唯一的工作线程，让后面的请求排不到执行。
            val blocker = executor.submit(0) {
                Thread.sleep(250L)
                "blocker"
            }
            val started = System.nanoTime()
            val timedOut = NineKeyDpWiring.sentencesAsync(
                "5468426842674", snapshot, chars, abbrev,
                timeoutMs = 40L,
                executor = executor,
            )
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            // 语义断言：超时后不返回句子。时延断言从宽——排队中的 dispatch 要等工作线程
            // 空出来才能观察到取消，真实 200ms 上限也同理（不会硬中断纯 CPU 计算）。
            assertTrue("timedOut=$timedOut", timedOut.isEmpty())
            assertTrue("elapsedMs=$elapsedMs", elapsedMs < 800L)
            blocker.get(2, TimeUnit.SECONDS)
            // 超时只是丢弃这一帧，不污染后续请求。
            assertEquals(
                NineKeyDpWiring.sentences("5468426842674", snapshot, chars, abbrev).sentences,
                NineKeyDpWiring.sentencesAsync("5468426842674", snapshot, chars, abbrev, executor = executor),
            )
        } finally {
            executor.close()
        }
    }

    @Test
    fun failuresAreSwallowedIntoAnEmptyResult() = runBlocking {
        val exploding: (String) -> List<String> = { throw IllegalStateException("boom") }
        // 54684 没有整串词条，字符源爆炸必须被吞成空结果。
        assertTrue(NineKeyDpWiring.sentencesAsync("54684", snapshot, exploding, abbrev).isEmpty())
    }

    @Test
    fun submitOnAClosedExecutorIsRejectedAndAsyncFallsBackToEmpty() = runBlocking {
        val executor = NineKeyDpExecutor("ninekey-dp-test-closed")
        executor.close()
        assertTrue(executor.isClosed)
        val rejected = runCatching { executor.submit(1) { "never" } }
        assertTrue(rejected.exceptionOrNull() is RejectedExecutionException)
        assertTrue(
            NineKeyDpWiring.sentencesAsync(
                "5468426", snapshot, chars, abbrev, executor = executor,
            ).isEmpty()
        )
    }

    @Test
    fun cancelBeforeDropsEarlierRequests() {
        val executor = NineKeyDpExecutor("ninekey-dp-test-cancel")
        try {
            val slow = executor.submit(1) {
                Thread.sleep(300L)
                "slow"
            }
            val fast = executor.submit(2) { "fast" }
            executor.cancelBefore(2)
            assertTrue(slow.isCancelled)
            assertFalse(fast.isCancelled)
            assertEquals("fast", fast.get(2, TimeUnit.SECONDS))
        } finally {
            executor.close()
        }
    }

    @Test
    fun concurrentRequestsKeepIndependentResults() = runBlocking {
        val inputs = listOf(
            "5468426842674",
            "buxianglijie",
            "5468426wo",
            "9694264244326",
        )
        val expected = inputs.map { NineKeyDpWiring.sentences(it, snapshot, chars, abbrev).sentences }
        val actual = inputs.map { raw ->
            async { NineKeyDpWiring.sentencesAsync(raw, snapshot, chars, abbrev) }
        }.map { it.await() }
        assertEquals(expected, actual)
    }

    @Test
    fun reusableScratchKeepsSegmentsStableAndCanBeReset() {
        val scratch = NineKeyDpSegmenter.threadScratch()
        val first = NineKeyDpSegmenter.segment("5468426842674", snapshot, chars, scratch = scratch)
        val firstWords = first.map { it.words.toList() }
        val second = NineKeyDpSegmenter.segment("5468426842674", snapshot, chars, scratch = scratch)
        assertEquals(firstWords, second.map { it.words.toList() })
        // 复用容器后，第一份返回值不能被第二遍改写。
        assertEquals(firstWords, first.map { it.words.toList() })
        scratch.reset()
        assertTrue(scratch.isClean())
        val third = NineKeyDpSegmenter.segment("5468426842674", snapshot, chars, scratch = scratch)
        assertEquals(
            NineKeyDpSegmenter.sentence(first),
            NineKeyDpSegmenter.sentence(third),
        )
    }

    @Test
    fun executorRunsOnANamedDaemonThread() {
        val executor = NineKeyDpExecutor()
        try {
            val thread = executor.submit(1) { Thread.currentThread() }.get(2, TimeUnit.SECONDS)
            assertEquals("ninekey-dp", thread.name)
            assertTrue(thread.isDaemon)
        } finally {
            executor.close()
        }
    }

    /** 与生产一致：默认执行器是单例，不额外暴露可变状态。 */
    @Test
    fun sharedExecutorIsReusable() {
        assertFalse(NineKeyDpExecutor.shared.isClosed)
        assertEquals("ninekey-dp", NineKeyDpExecutor.shared.threadNameForTests)
    }
}
