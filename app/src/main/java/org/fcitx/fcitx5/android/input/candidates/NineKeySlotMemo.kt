/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * P 段：发布路径上的「同键复用」小 LRU 缓存。
 *
 * 一次按键往往触发两次以上的 `publishLocalCandidates()`（下一词预测就绪、整句 DP 就绪、
 * 分词计划就绪都会重新发布），而这些重发的输入串完全相同。分段 DP 与八表取词是发布里最贵的
 * 两段，重复跑纯属浪费，所以按「缓存键」复用：键不同就重算，键相同直接返回上次结果。
 *
 * 279：默认容量仍是 1（等价于旧单槽语义，既有测试与调用方不受影响）；可以落到 2 以上的
 * 调用方（分段 DP、取词结果）用少量槽位覆盖「退格一位 → 再打回来」「左列回选」这类来回
 * 震荡的串，避免每次都把最贵的一段重跑一遍。
 *
 * 结果连 null 一起缓存 —— 否则「这一串确实没有分段计划」会每键重算一遍。键里需要包含所有
 * 会影响结果的输入（数字串、词库代数、音节表身份、开关、前文），由调用方拼接。
 *
 * 只在主线程使用（与 `publishLocalCandidates` 同线程），因此不加锁；纯 JVM 单测可直接验证
 * 命中/失效语义。
 */
internal class NineKeySlotMemo<V>(private val capacity: Int = DEFAULT_CAPACITY) {

    /** null 也是有效结果，所以不能直接用 Map 的 null 表示「未命中」。 */
    private class Slot<V>(val value: V?)

    private val entries =
        object : LinkedHashMap<String, Slot<V>>(capacity, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, Slot<V>>
            ): Boolean = size > capacity
        }

    private var hits = 0
    private var misses = 0

    /** 命中则返回上次结果（可能是 null），否则计算并记住。 */
    fun get(label: String, compute: () -> V?): V? {
        val slot = entries[label]
        if (slot != null) {
            hits++
            return slot.value
        }
        misses++
        val fresh = compute()
        entries[label] = Slot(fresh)
        return fresh
    }

    /** 只写槽：调用方自己决定「空结果不缓存」这类策略时用。 */
    fun put(label: String, value: V) {
        entries[label] = Slot(value)
    }

    /** 命中时返回值（值本身可能为 null）；未命中同样返回 null，需要时先用 [contains]。 */
    fun cachedValue(label: String): V? = entries[label]?.value

    fun contains(label: String): Boolean = entries.containsKey(label)

    fun invalidate() {
        entries.clear()
    }

    val hitCount: Int get() = hits

    val missCount: Int get() = misses

    val isCached: Boolean get() = entries.isNotEmpty()

    /** 单测隔离用。 */
    fun reset() {
        invalidate()
        hits = 0
        misses = 0
    }

    companion object {
        /** 旧单槽语义；只有明确需要震荡复用的调用方才会调大。 */
        const val DEFAULT_CAPACITY = 1
    }
}
