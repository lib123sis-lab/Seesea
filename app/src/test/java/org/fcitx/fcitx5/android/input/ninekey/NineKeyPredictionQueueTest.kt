/*
 * Copyright (C) 2026 Penguin Lexicon
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.fcitx.fcitx5.android.input.ninekey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 卡顿整改的异步契约：按键路径只登记任务（微秒级），重活跑在 [NineKeyPredictionQueue.submit]
 * 里；结果回来时如果词库已重载或队列已 [NineKeyPredictionQueue.reset]，必须整份丢弃，
 * 不能写入缓存、也不能触发 UI 刷新（异步回序丢弃）。
 */
class NineKeyPredictionQueueTest {

    /** 手动驱动的线程池：测试自己决定「后台任务什么时候算完」。 */
    private class ManualExecutor {
        val tasks = ArrayList<Runnable>()
        fun submit(task: Runnable) {
            tasks.add(task)
        }

        fun runAll() {
            while (tasks.isNotEmpty()) {
                val batch = ArrayList(tasks)
                tasks.clear()
                batch.forEach { it.run() }
            }
        }
    }

    private fun queue(
        cache: NineKeyPredictionCache = NineKeyPredictionCache(),
        generation: () -> Int = { 1 },
        executor: ManualExecutor = ManualExecutor(),
        ready: MutableList<String> = ArrayList(),
    ): Triple<NineKeyPredictionQueue, ManualExecutor, MutableList<String>> {
        val q = NineKeyPredictionQueue(
            cache = cache,
            freshGeneration = generation,
            submit = executor::submit,
            onReady = { ready.add(it) },
        )
        return Triple(q, executor, ready)
    }

    @Test
    fun requestStartsOneBackgroundTaskAndReturnsEmptyFirstTime() {
        val (q, executor, _) = queue()
        var calls = 0
        q.computeWith { calls++; listOf("你们") }

        assertEquals(emptyList<String>(), q.request("我们"))
        assertEquals("我们", q.inFlight())
        assertEquals(1, executor.tasks.size)
        assertEquals(0, calls) // 计算还没开始：按键路径上没有同步跑全词表扫描

        executor.runAll()

        assertEquals(1, calls)
        assertNull(q.inFlight())
    }

    @Test
    fun secondRequestForTheSameWordDoesNotStartAnotherTask() {
        val (q, executor, _) = queue()
        var calls = 0
        q.computeWith { calls++; listOf("你们") }

        q.request("我们")
        q.request("我们")
        assertEquals(1, executor.tasks.size)

        executor.runAll()
        // 算完之后再来一次：这次走缓存同步返回，不排新任务，仍然只算过一次。
        assertEquals(listOf("你们"), q.request("我们"))
        assertEquals(1, calls)
        assertEquals(0, executor.tasks.size)
    }

    @Test
    fun readyCallbackFiresOnceWithThePreviousWord() {
        val (q, executor, ready) = queue()
        q.computeWith { listOf("你们") }

        q.request("我们")
        executor.runAll()

        assertEquals(listOf("我们"), ready)
    }

    @Test
    fun backToBackCommitOnlyKeepsTheLatestPendingWord() {
        val (q, executor, ready) = queue()
        q.computeWith { previous -> listOf("$previous-预测") }

        // 用户连点上屏：a 在算，b、c 先后到达，只留 c。
        q.request("a")
        assertEquals(emptyList<String>(), q.request("b"))
        assertEquals(emptyList<String>(), q.request("c"))
        assertEquals("c", q.pending())

        executor.runAll()

        assertEquals(listOf("a", "c"), ready)
        assertEquals(listOf("c-预测"), q.request("c"))
        assertNull(q.pending())
    }

    @Test
    fun resultComputedAgainstAnOldLexiconIsDropped() {
        var generation = 1
        val cache = NineKeyPredictionCache()
        val (q, executor, ready) = queue(cache = cache, generation = { generation })
        q.computeWith { listOf("你们") }

        q.request("我们")
        generation = 2 // 计算期间词库被重载
        executor.runAll()

        // 旧词表的预测既不进缓存、也不回调 UI。
        assertTrue(ready.isEmpty())
        assertEquals(0, cache.size())
        assertNull(q.inFlight())
    }

    @Test
    fun resetDropsTheInFlightResultAndKeepsTheComputerInjected() {
        val (q, executor, ready) = queue()
        var calls = 0
        q.computeWith { calls++; listOf("你们") }

        q.request("我们")
        q.reset() // 关掉下一词预测 / 关闭 bigram 模型
        assertNull(q.inFlight())
        assertNull(q.pending())

        executor.runAll()

        assertTrue(ready.isEmpty())
        // detach→attach 之后还要能继续算：reset 不能把 computeFor 清空。
        q.request("我们")
        executor.runAll()
        assertEquals(2, calls)
        assertEquals(listOf("我们"), ready)
    }

    @Test
    fun throwingComputerYieldsEmptyListInsteadOfCrashing() {
        val (q, executor, ready) = queue()
        q.computeWith { throw IllegalStateException("corrupt model") }

        q.request("我们")
        executor.runAll()

        assertEquals(listOf("我们"), ready)
        assertEquals(emptyList<String>(), q.request("我们"))
        assertNull(q.inFlight())
    }

    @Test
    fun blankPreviousWordIsANoOp() {
        val (q, executor, ready) = queue()
        q.computeWith { listOf("不该出现") }

        assertEquals(emptyList<String>(), q.request(""))
        assertTrue(executor.tasks.isEmpty())
        assertTrue(ready.isEmpty())
    }
}
