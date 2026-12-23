/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 后台分段计划的回写闸门（清单 118：>3 位 DP 异步）。
 *
 * 这三条以前是内联在 `post { }` 里的 `&&` 链，没有单测；键盘上「继续按键期间旧分段贴上来」
 * 属于偶发且难复现，所以把判定抽成纯函数钉住。
 */
class NineKeyAsyncPlanGuardTest {

    @Test fun identicalDigitsInANewRunOrDictionaryReplacePendingWork() {
        val pending = mutableListOf<Runnable>()
        val executor = org.fcitx.fcitx5.android.input.ninekey.LatestOnlyExecutor(dispatch = { pending.add(it) })
        val completed = mutableListOf<String>()
        fun submit(run: Long, generation: Int) = executor.submit(
            NineKeyAsyncPlanGuard.key(run, generation, "9678")
        ) { completed.add("$run/$generation") }!!
        assertFalse(submit(1, 1).deduped)
        assertTrue(submit(1, 1).deduped)
        assertFalse(submit(1, 2).deduped)
        assertFalse(submit(2, 2).deduped)
        pending.single().run()
        org.junit.Assert.assertEquals(listOf("2/2"), completed)
    }

    private fun gate(
        requestSeq: Int = 7,
        currentSeq: Int = 7,
        planBuffer: String = "5468426",
        currentBuffer: String = "5468426",
        planGeneration: Int = 3,
        currentGeneration: Int = 3,
    ) = NineKeyAsyncPlanGuard.shouldPublish(
        requestSeq = requestSeq,
        currentSeq = currentSeq,
        planBuffer = planBuffer,
        currentBuffer = currentBuffer,
        planGeneration = planGeneration,
        currentGeneration = currentGeneration,
    )

    @Test
    fun publishesWhenNothingChangedWhileThePlanWasComputed() {
        assertTrue(gate())
    }

    @Test
    fun dropsTheResultOfAnOvertakenRequest() {
        // 同一个串排了两次队：只有最后一次请求（seq 更大）的回写有效。
        assertFalse(gate(requestSeq = 6, currentSeq = 7))
    }

    @Test
    fun dropsTheResultAfterTheUserTypedAnotherDigit() {
        assertFalse(gate(planBuffer = "5468426", currentBuffer = "54684267"))
    }

    @Test
    fun dropsTheResultAfterTheDictionaryWasHotReloaded() {
        assertFalse(gate(planGeneration = 3, currentGeneration = 4))
    }

    @Test
    fun everySingleConditionIsLoadBearing() {
        // 任意一条不满足都必须丢：顺序无关、不可短路掩盖。
        assertFalse(gate(currentSeq = 8))
        assertFalse(gate(currentBuffer = ""))
        assertFalse(gate(currentGeneration = 0))
    }
}
