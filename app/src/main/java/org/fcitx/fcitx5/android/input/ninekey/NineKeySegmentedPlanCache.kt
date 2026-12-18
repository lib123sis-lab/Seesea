/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeySlotMemo

/**
 * G76 ③：分段计划的小 LRU（[DEFAULT_CAPACITY] 槽）。
 *
 * 键 = 数字串 + 词表代次。代次进键是必须的：词表热重载后旧 plan 里的词可能已经不在表里，
 * 只按数字串命中的话会把废词贴回候选条。
 *
 * 覆盖「退格一位再打回来」「同一帧多次重发」「左列回选相邻切分」这些来回震荡的串；null
 * （这一串确实没有分段计划）也缓存 —— 否则每键都要为一条无解的串重跑一遍 64–87ms 的 DP。
 *
 * 只在主线程读写（与 `publishLocalCandidates` 同线程），因此沿用不加锁的 [NineKeySlotMemo]。
 */
internal class NineKeySegmentedPlanCache(
    capacity: Int = DEFAULT_CAPACITY,
) {

    private val slots = NineKeySlotMemo<NineKeySegmentedCandidates.Plan?>(capacity)

    /**
     * 命中则直接返回缓存的结果（可能是 null），否则用 [compute] 算一份并记住。
     *
     * 调用方要区分「命中了 null」和「没命中」时用 [contains] 先问一次。
     */
    fun get(
        digits: String,
        generation: Int,
        compute: () -> NineKeySegmentedCandidates.Plan?,
    ): NineKeySegmentedCandidates.Plan? = slots.get(label(digits, generation), compute)

    /** 只读命中值（未命中同样返回 null，需要时先用 [contains]）。 */
    fun peek(digits: String, generation: Int): NineKeySegmentedCandidates.Plan? =
        slots.cachedValue(label(digits, generation))

    fun contains(digits: String, generation: Int): Boolean =
        slots.contains(label(digits, generation))

    fun put(digits: String, generation: Int, plan: NineKeySegmentedCandidates.Plan?) {
        slots.put(label(digits, generation), plan)
    }

    /** 上屏/清空整段会话后释放槽位；语义上不是必须（代次已在键里），只是别留垃圾。 */
    fun invalidate() = slots.invalidate()

    val hitCount: Int get() = slots.hitCount

    val missCount: Int get() = slots.missCount

    companion object {
        /** 4 槽足够覆盖「退格一位 → 再打回来」与相邻切分；再多只是白占内存。 */
        const val DEFAULT_CAPACITY = 4

        private fun label(digits: String, generation: Int): String = digits + '|' + generation
    }
}
