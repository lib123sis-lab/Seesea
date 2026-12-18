/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

/**
 * 九键「快速打字卡顿」整改：把按键路径上可以缓存/可以搬走的部分抽成纯 JVM 组件。
 *
 * 这一层刻意不引用任何 Android 类，所以单测直接跑在 JVM 上：
 * - [NineKeyPredictionCache]：前一词 → 预测词的 LRU，按词库 generation 失效；
 * - [NineKeyPredictionQueue]：单飞（single-flight）异步计算 + 回序丢弃；
 * - [NineKeyReadingCache]：词 → 拼音的 LRU，避免同一帧里同一个词被查三遍。
 *
 * 线程模型：三个类都可以被主线程与后台线程同时访问，内部各自 `synchronized`。
 */

/**
 * 词 → 预测词的 LRU。
 *
 * [NineKeySentenceKeyboard.predictNext] 是一次全词表扫描（`lexicon.index.forEachWord`），在
 * 150k 词量级上是几十毫秒级的主线程工作。结果按「前一词」缓存后，同一次 composition 的每个
 * 按键都能直接命中；[generation] 用来在词库重载（安装/删除外置词库包）后一次性作废旧结果。
 */
internal class NineKeyPredictionCache(private val capacity: Int = DEFAULT_CAPACITY) {

    private class Entry(val generation: Int, val words: List<String>)

    private val entries = object : LinkedHashMap<String, Entry>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean =
            size > capacity
    }

    private var hitCount = 0
    private var missCount = 0
    private var staleCount = 0

    /**
     * @param generation 当前词库代数；条目代数不同即视为未命中并顺手丢弃。
     * @return 预测词（可能为空列表）或 null 表示需要重新计算。
     */
    fun get(previous: String, generation: Int): List<String>? = synchronized(this) {
        val entry = entries[previous]
        if (entry == null) {
            missCount++
            return null
        }
        if (entry.generation != generation) {
            entries.remove(previous)
            staleCount++
            missCount++
            return null
        }
        hitCount++
        entry.words
    }

    /**
     * 写入一条结果，带上算它时用的词库代数。代数是否过期由调用方（[NineKeyPredictionQueue]）
     * 决定：那边的结果在回填前会比一次代数，旧词库的结果根本不会走到这里。
     */
    fun put(previous: String, words: List<String>, generation: Int) {
        synchronized(this) { entries[previous] = Entry(generation, words) }
    }

    fun size(): Int = synchronized(this) { entries.size }

    fun hits(): Int = synchronized(this) { hitCount }

    fun misses(): Int = synchronized(this) { missCount }

    /** 因为词库代数变化而被丢弃的次数（诊断/测试用）。 */
    fun stale(): Int = synchronized(this) { staleCount }

    fun clear() {
        synchronized(this) {
            entries.clear()
            hitCount = 0
            missCount = 0
            staleCount = 0
        }
    }

    companion object {
        /** 一次会话里用户回看的前一词通常只有几个；16 条足够覆盖，也不会无界增长。 */
        const val DEFAULT_CAPACITY = 16
    }
}

/**
 * 单飞异步计算：同一时刻只跑一个 [NineKeyPredictionCache] 的填充任务。
 *
 * 按键路径只做「查缓存 / 登记任务」，真正昂贵的 `compute` 交给 [submit]（键盘传
 * `Thread(...)`，测试传直接执行）。结果回填前再比一次词库代数：计算期间词库被重载的话
 * 结果属于旧词库，直接丢弃，不触发 [onReady]（这就是「异步回序丢弃」）。
 */
internal class NineKeyPredictionQueue(
    private val cache: NineKeyPredictionCache,
    private val freshGeneration: () -> Int,
    private val submit: (Runnable) -> Unit,
    private val onReady: (previous: String) -> Unit,
) {

    private val lock = Any()

    private var inFlight: String? = null

    /** 计算中又来了新词时只留最后一个，避免 Commit 连发时堆任务。 */
    private var pending: String? = null

    /**
     * 取预测词：命中缓存同步返回；未命中返回空列表并登记后台计算。
     */
    fun request(previous: String): List<String> {
        if (previous.isEmpty()) return emptyList()
        val generation = freshGeneration()
        cache.get(previous, generation)?.let { return it }
        val start = synchronized(lock) {
            if (inFlight == previous) return emptyList()
            if (inFlight != null) {
                // 连点上屏时后面的一定比前面的新：pending 只留最新一个，旧的直接被覆盖。
                pending = previous
                return emptyList()
            }
            inFlight = previous
            true
        }
        if (start) submitIfNeeded(previous, generation)
        return emptyList()
    }

    private fun submitIfNeeded(previous: String, generation: Int) {
        val startedEpoch = synchronized(lock) { epoch }
        submit(
            Runnable {
                val words = runCatching { computeFor(previous) }.getOrDefault(emptyList())
                finish(previous, generation, startedEpoch, words)
            }
        )
    }

    /** 由 [NineKeySentenceKeyboard] 注入真实实现；默认返回空表（纯 JVM 场景）。 */
    @Volatile
    private var computeFor: (String) -> List<String> = { emptyList() }

    /** [reset] 每调用一次自增：在飞的任务回来时发现代数已变，就直接丢弃结果。 */
    private var epoch = 0

    fun computeWith(compute: (String) -> List<String>) {
        computeFor = compute
    }

    private fun finish(previous: String, startedGeneration: Int, startedEpoch: Int, words: List<String>) {
        val current = freshGeneration()
        // 计算期间词库被重载（安装/删除外置词库包）或预测被整体关掉（[reset]）时，这份预测
        // 已经不属于当前状态：直接丢弃，既不写入缓存也不触发 UI 刷新，避免候选条按过期词表
        // 回序跳动（异步回序丢弃）。
        val accepted = startedGeneration == current && synchronized(lock) { startedEpoch == epoch }
        if (accepted) cache.put(previous, words, current)
        val next = synchronized(lock) {
            if (inFlight == previous) inFlight = null
            val queued = pending
            pending = null
            if (queued != null && queued != previous) {
                inFlight = queued
                queued
            } else {
                null
            }
        }
        if (next != null) submitIfNeeded(next, current)
        if (accepted) onReady(previous)
    }

    /** 诊断/测试：正在计算的前一词。 */
    fun inFlight(): String? = synchronized(lock) { inFlight }

    fun pending(): String? = synchronized(lock) { pending }

    /** 作废所有在飞/排队任务（关掉预测、关闭 bigram 模型时用），实现保留。 */
    fun reset() {
        synchronized(lock) {
            inFlight = null
            pending = null
            epoch++
        }
    }
}

/**
 * 词 → 拼音的 LRU（按词库 generation 失效）。
 *
 * 同一个候选在一次 `publishLocalCandidates` 里会被问 3–4 次读音：`readingAwareCandidates`、
 * 左列排序的 `longestCandidateCode`、`readingOf`、`initialsOfWord`。每次都走
 * `NineKeyFull.pinyinOf` 的话，30 个候选就是上百次表查询；缓存后每个词只查一次。
 */
internal class NineKeyReadingCache(private val capacity: Int = DEFAULT_CAPACITY) {

    private val entries = object : LinkedHashMap<String, String>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > capacity
    }

    private var hitCount = 0
    private var missCount = 0
    private var generation: Int = Int.MIN_VALUE

    /**
     * 未登录词返回 null，但这个 null 也会被缓存（用 [NONE] 占位），否则「查不到」的词每次
     * 都会重新走一遍表查询——未登录词在长串输入里恰恰是最多的。
     */
    fun pinyin(word: String, currentGeneration: Int, compute: (String) -> String?): String? {
        if (word.isEmpty()) return null
        synchronized(this) {
            if (currentGeneration != generation) {
                entries.clear()
                generation = currentGeneration
                hitCount = 0
                missCount = 0
            }
            val cached = entries[word]
            if (cached != null) {
                hitCount++
                return if (cached == NONE) null else cached
            }
            missCount++
        }
        val computed = runCatching { compute(word) }.getOrNull()
        synchronized(this) {
            if (currentGeneration == generation) {
                entries[word] = computed ?: NONE
            }
        }
        return computed
    }

    fun size(): Int = synchronized(this) { entries.size }

    fun hits(): Int = synchronized(this) { hitCount }

    fun misses(): Int = synchronized(this) { missCount }

    fun clear() {
        synchronized(this) {
            entries.clear()
            hitCount = 0
            missCount = 0
            generation = Int.MIN_VALUE
        }
    }

    companion object {
        /** 4096 个词的词条 + 读音大约几百 KB，够覆盖十几分钟的连续输入。 */
        const val DEFAULT_CAPACITY = 4096

        private const val NONE = "\u0000"
    }
}
