/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 后台分段计划的回写闸门。
 *
 * 4–8 位数字串的分段 DP 在 [org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard]
 * 的 `DP_EXECUTOR` 上跑（清单 118：>3 位一律异步）。算的过程中用户可能继续按键、也可能触发热重载，
 * 所以结果回到主线程时必须同时满足三件事，否则会把「上一串的分段」当成「这一串的分段」贴到候选条上：
 *
 * 1. 请求序号仍是当前序号——同一串重复排队时，只有最后一次请求的回写有效；
 * 2. 算的时候的数字串仍是当前数字串——用户没继续按；
 * 3. 算的时候的词表代次仍是当前代次——词表没被热重载。
 *
 * 这三条以前是内联在 `post { }` 里的 `&&` 链，没有单测；抽出来是为了让「过期结果丢弃」这件事可以被钉住。
 */
internal object NineKeyAsyncPlanGuard {
    // Both executors are shared by keyboard views. Only deduplicate within the same run.
    fun key(runId: Long, generation: Int, digits: String) = "$runId:$generation:$digits"

    /**
     * @param requestSeq 排队时拿到的序号
     * @param currentSeq 回写时的当前序号
     * @param planBuffer 计算时用的数字串
     * @param currentBuffer 回写时的数字串（`digitBuffer`）
     * @param planGeneration 计算时的词表代次
     * @param currentGeneration 回写时的词表代次
     */
    fun shouldPublish(
        requestSeq: Int,
        currentSeq: Int,
        planBuffer: String,
        currentBuffer: String,
        planGeneration: Int,
        currentGeneration: Int,
    ): Boolean = requestSeq == currentSeq &&
        planBuffer == currentBuffer &&
        planGeneration == currentGeneration
}
