/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

/**
 * 三.4 统一的四类学习信号。
 *
 * 之前每个入口各写一套：点选走 `ranker.record(SELECT)`，自动上屏走 `AUTO_COMMIT`，划过走
 * `noteIgnored`，删除没有信号。这里把它们收成同一个枚举，权重集中在一处配置，三层记忆
 * （[LearningMemory]）和旧词频表（[UserCandidateRanker]）都从这里取数。
 */
enum class LearningSignal(
    /** 落到 [LearningMemory] 时的权重；负数是负样本。 */
    val memoryWeight: Double,
) {
    /** 用户点选了候选。 */
    SELECTED(1.0),

    /** 键盘自动上屏（空格/标点顶字），比点选弱一半。 */
    COMMITTED(0.5),

    /**
     * 候选一直在首屏但被用户划过。不直接扣分：由 [LearningMemory.notePassedOver] 累计
     * 3 次才扣一次，避免误伤只是没来得及点的词。
     */
    PASSED_OVER(-0.5),

    /** 上屏之后又删掉：最明确的“这个词不是我要的”。 */
    DELETED(-1.5),
}

/**
 * 一次学习事件。
 *
 * [pkg] 是当前输入法所服务的应用包名（二.2 的应用分桶键），拿不到时用
 * [LearningMemory.DEFAULT_PACKAGE]；[code] 是输入码，词频表那一侧需要，记忆层不用。
 */
data class LearningEvent(
    val signal: LearningSignal,
    val word: String,
    val pkg: String = LearningMemory.DEFAULT_PACKAGE,
    val code: String? = null,
    /** 0 表示“用管道的时钟”，方便调用方直接透传 UI 事件时间。 */
    val timestampMs: Long = 0L,
)

/** 学习事件的接收端，便于以后把事件改成异步队列而不用改调用方。 */
fun interface LearningEventSink {
    fun onEvent(event: LearningEvent)
}

/**
 * 把统一事件同时喂给词频表和三层的记忆。
 *
 * 两步是独立的：没有 [code] 时只更新记忆层（点选本来就已经被引擎写进词频表了，这里再写一次
 * 相当于把 +1 记两遍，所以**接线时二选一**：要么引擎继续自己写词频表、管道只写记忆层，
 * 要么引擎只发事件、由管道写词频表；不要两边都写）。
 */
class LearningPipeline(
    private val ranker: UserCandidateRanker,
    private val memory: LearningMemory,
    private val clock: () -> Long = System::currentTimeMillis,
) : LearningEventSink {

    /** 三.3 `CandidateQuerySource` 预留的查询面。 */
    val query: LearningQuerySource = LearningMemoryQuerySource(memory)

    override fun onEvent(event: LearningEvent) {
        val word = event.word.trim()
        if (word.isEmpty()) return
        val pkg = event.pkg.ifBlank { LearningMemory.DEFAULT_PACKAGE }
        val ts = if (event.timestampMs > 0L) event.timestampMs else clock()
        val code = event.code?.trim()?.takeIf { it.isNotEmpty() }
        // 二.2 bridge: when the ranker already mirrors into the very same memory (see
        // UserCandidateRanker.attachMemory), the memory writes happen inside the ranker with the
        // explicit package bucket. Writing them here as well would count every event twice.
        val mirrored = ranker.attachedMemory() === memory
        when (event.signal) {
            LearningSignal.SELECTED -> {
                if (!mirrored) {
                    memory.record(pkg, word, ts, LearningSignal.SELECTED.memoryWeight)
                    memory.noteSelected(pkg, word)
                }
                if (code != null) ranker.record(word, code, UserCandidateRanker.Kind.SELECT, pkg = pkg)
            }

            LearningSignal.COMMITTED -> {
                if (!mirrored) memory.record(pkg, word, ts, LearningSignal.COMMITTED.memoryWeight)
                if (code != null) {
                    ranker.record(word, code, UserCandidateRanker.Kind.AUTO_COMMIT, pkg = pkg)
                }
            }

            LearningSignal.PASSED_OVER -> {
                if (!mirrored) memory.notePassedOver(pkg, word, ts)
                if (code != null) ranker.notePassedOver(word, code, pkg)
            }

            LearningSignal.DELETED -> {
                if (!mirrored) memory.noteDeleted(pkg, word, ts)
                if (code != null) ranker.noteDeletedAfterCommit(word, code, pkg)
            }
        }
    }

    /**
     * 切走输入法 / 收起键盘：先给还没上屏的词记负样本，再清空会话层。
     *
     * [code] 是这一屏的输入码，[words] 是用户已经看到但没选的候选。逐个转发给词频表的
     * [UserCandidateRanker.noteSwitched]，同时让记忆层丢掉本次会话的临时提权。
     */
    fun onSwitchAway(pkg: String, code: String?, words: List<String> = emptyList()) {
        val normalizedPkg = pkg.ifBlank { LearningMemory.DEFAULT_PACKAGE }
        val mirrored = ranker.attachedMemory() === memory
        if (code != null && code.isNotBlank()) {
            for (word in words) {
                val trimmed = word.trim()
                if (trimmed.isEmpty()) continue
                // With the bridge on, noteSwitched already penalizes the memory row and clears
                // the session layer, so the extra memory call below must not repeat the penalty.
                ranker.noteSwitched(trimmed, code, normalizedPkg)
            }
        }
        if (mirrored) memory.clearSession() else memory.noteSwitched(normalizedPkg)
    }
}

/**
 * 三.3 `CandidateQuerySource` 预留的查询接口（**不实现引擎**）。
 *
 * 候选来源聚合器只要问两个问题：
 * - [boost]：当前应用下这个词要不要加权，加多少；
 * - [topWords]：当前应用下最常用的是哪些词，用来补引擎词表里没有的候选。
 *
 * 引擎接线时把 `LearningMemory`/`LearningPipeline.query` 当作一个 `CandidateQuerySource`
 * 的数据源即可，不需要改动本文件。
 */
interface LearningQuerySource {
    fun boost(pkg: String, word: String, nowMs: Long): Double

    fun topWords(pkg: String, limit: Int): List<String>
}

/** 把 [LearningMemory] 适配成 [LearningQuerySource]。 */
class LearningMemoryQuerySource(
    private val memory: LearningMemory,
    private val clock: () -> Long = System::currentTimeMillis,
) : LearningQuerySource {

    override fun boost(pkg: String, word: String, nowMs: Long): Double =
        memory.boost(pkg, word, nowMs)

    override fun topWords(pkg: String, limit: Int): List<String> =
        memory.topWords(pkg, limit, clock())
}
