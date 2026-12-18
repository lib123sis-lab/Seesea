// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.os.Trace
import android.view.View
import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.input.candidates.NineKeyAsyncPlanGuard
import org.fcitx.fcitx5.android.input.candidates.NineKeyCharacters
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyPerf
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.input.ninekey.LatestOnlyExecutor
import org.fcitx.fcitx5.android.input.ninekey.NineKeyDpWiring
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedPlanCache

/** Cache and latest-only background tasks for one keyboard. */
internal class NineKeySentencePlans(
    private val host: android.view.View,
    private val currentDigits: () -> String,
    private val segmentReading: (String) -> String?,
    private val fixtureTimingActive: () -> Boolean,
    private val publishLocalCandidates: () -> Unit,
) {
    private val context get() = host.context
    private companion object {
        /** 卡顿整改（审计 A）：超过这个位数就把整句 DP 交给后台线程，主线程不再等它。 */
        private const val DP_SYNC_DIGITS = 3

        /**
         * P：同理，分段计划（每段 topN）超过这个位数也交给后台，本帧先只出普通候选。
         *
         * 审计缺陷 3：这里原来是 8，于是 4–8 位的分段 DP 仍压在主线程（`SEGMENTED_PLAN_MIN_DIGITS = 4`
         * 正好落在这个区间里）。降到 [DP_SYNC_DIGITS] 之后分段计划不存在同步路径，全部走
         * [SEGMENT_DP_EXECUTOR]，过期回调由执行器的 seq + 「串未变」+ 词表 generation 三道校验丢弃。
         */
        private const val SEGMENTED_PLAN_SYNC_DIGITS = DP_SYNC_DIGITS
        /**
         * G76 ①：后台 DP 拆成两条「最新优先」单线程 —— 分段计划与整句 DP 互不顶替、互不排队。
         *
         * 原来是同一条单线程 FIFO：快打时每键排进去两个 64–87ms 的任务，旧串照算，用户看到的
         * 分段 chip 会落后 1–3 键。现在每条线程只有一个待执行槽，新串顶掉还没开始的旧串。
         */
        private val SENTENCE_DP_EXECUTOR: LatestOnlyExecutor =
            LatestOnlyExecutor(threadName = "ninekey-dp-sentence")

        private val SEGMENT_DP_EXECUTOR: LatestOnlyExecutor =
            LatestOnlyExecutor(threadName = "ninekey-dp-segment")
    }

    fun invalidateSegments() = segmentedPlanCache.invalidate()

    /**
     * 二.8：整串 DP 切分出的整句候选（`5468426842674` → `今天天气`）。
     *
     * 只在开关打开且有真实词表时计算；≤[DP_SYNC_DIGITS] 位同步跑，超长/无解/异常一律返回空，
     * 调用方退回逐词候选，所以解释不了的一条串只会少一个 chip，不会把候选条清空。数字段交给
     * [NineKeyDpWiring]，字母段按简拼精确查 `abbrev-letters.tsv`（不做前缀/模糊匹配）。九键键位
     * 目前只产出数字，混输分支是给同时保留字母的输入路径和测试用的。
     */
    fun dpSentenceCandidates(buffer: String): List<String> {
        val generation = NineKeyLexicon.generation()
        if (buffer == dpCacheBuffer && generation == dpCacheGeneration) return dpCacheResult
        // 卡顿整改（审计 A）：13 位串的 DP 每键要 300+ 次四表查询，全部压在主线程，
        // 长串连打时按键会顶住。短串（≤ DP_SYNC_DIGITS）一次只要几毫秒，同步算；
        // 更长的串改到单线程后台。
        if (buffer.length > DP_SYNC_DIGITS) {
            scheduleDpSentence(buffer)
            // 审计补丁 ①：新串的第一帧不能空手——整句 chip 消失再重现会让条上 take(30) 跟着重排，
            // 用户看到的就是「候选栏闪一下」。旧结果覆盖的若是新串的前缀，就继续当 stale 占位
            // （dpStaleBuffer 非空 = 这几条整句其实对应更短的那个串），后台结果回来再换掉。
            val stale = dpCacheBuffer
            if (stale != null &&
                stale.isNotEmpty() &&
                stale.length < buffer.length &&
                buffer.startsWith(stale) &&
                dpCacheResult.isNotEmpty()
            ) {
                dpStaleBuffer = stale
                DebugBus.record(
                    DebugBus.Level.DEBUG, "ninekey.dp.stale", "buffer=$buffer stale=$stale"
                )
                return dpCacheResult
            }
            dpStaleBuffer = null
            return emptyList()
        }
        val result = computeDpSentenceCandidates(buffer)
        dpCacheBuffer = buffer
        dpCacheGeneration = generation
        dpCacheResult = result
        dpStaleBuffer = null
        return result
    }

    var dpCacheBuffer: String? = null
        private set
    private var dpCacheGeneration: Int = -1
    var dpCacheResult: List<String> = emptyList()
        private set

    /**
     * 当前展示的整句候选实际对应的串：非空表示它是「更短前缀」的旧结果（stale 占位）。
     * 只用于诊断与后续替换判断，不参与排序。
     */
    var dpStaleBuffer: String? = null
        private set

    /** 后台 DP 的在算串：同一个串只排一次任务。 */
    private fun scheduleDpSentence(buffer: String) {
        // 超长串仍然直接放弃：DP 的候选会随位数指数增长，后台线程也不该接这种活。
        if (buffer.length > NineKeyDpWiring.MAX_DIGITS_SYNC) return
        val snapshot = NineKeyLexicon.current()
        val generation = NineKeyLexicon.generation()
        val characters = NineKeyCharacters.current()
        val enabled = NineKeyPrefs.dpSentences(context)
        SENTENCE_DP_EXECUTOR.submit(buffer) { seq ->
            // G76 ①：排队期间已经被新按键顶掉/词表热重载 —— 不跑 DP，直接放弃。
            if (!SENTENCE_DP_EXECUTOR.isLatest(seq)) return@submit
            if (generation != NineKeyLexicon.generation()) return@submit
            val sentences = if (!enabled || snapshot == null) {
                emptyList()
            } else {
                NineKeyPerf.timedMicros("bg.sentence") {
                    NineKeySentenceDecoder.computeDpSentences(buffer, snapshot, characters)
                }
            }
            host.post {
                // 审计补丁 ②：词表热重载后旧 snapshot 的结果不能再用（词可能已经不在表里）。
                val publish = seq == SENTENCE_DP_EXECUTOR.latestSeq &&
                    currentDigits() == buffer &&
                    generation == NineKeyLexicon.generation()
                if (publish) {
                    dpCacheBuffer = buffer
                    dpCacheGeneration = generation
                    dpCacheResult = sentences
                    dpStaleBuffer = null
                    if (host.isAttachedToWindow) publishLocalCandidates()
                }
            }
        }
    }

    private fun computeDpSentenceCandidates(buffer: String): List<String> {
        if (buffer.length < NineKeyDpWiring.MIN_WORD_DIGITS) return emptyList()
        if (!NineKeyPrefs.dpSentences(context)) return emptyList()
        if (buffer.length > NineKeyDpWiring.MAX_DIGITS_SYNC) {
            DebugBus.record(
                DebugBus.Level.DEBUG, "ninekey.dp.skip", "len=${buffer.length} reason=too_long"
            )
            return emptyList()
        }
        val snapshot = NineKeyLexicon.current() ?: return emptyList()
        val characters = NineKeyCharacters.current()
        return NineKeySentenceDecoder.computeDpSentences(buffer, snapshot, characters)
    }

    /**
     * 二.9：整串 DP 的「分段候选」版本（`5468426842674` → `[今天] [天气]`）。
     *
     * 与 [dpSentenceCandidates] 的整句候选并存：整句仍是第一条 chip（老用户习惯不变），分段
     * 候选跟在后面，让用户能只上屏第一段、再用剩余数字继续选。结果按「数字串 + 词表代次」放进
     * [NineKeySegmentedPlanCache] 的小 LRU（G76 ③）：退格一位再打回来、同一帧多次重发都直接
     * 复用；词表换代后键不同，旧 plan 不会被取到。
     */
    fun segmentedPlan(buffer: String): NineKeySegmentedCandidates.Plan? {
        if (!NineKeyPrefs.dpSentences(context)) return null
        val generation = NineKeyLexicon.generation()
        // G76 ③：命中就直接复用（含「这一串确实没有分段」的 null），不再重跑 64–87ms 的 DP。
        if (segmentedPlanCache.contains(buffer, generation)) {
            return segmentedPlanCache.peek(buffer, generation)
        }
        // P：分段计划本身也是一次 DP（16 位串要试几百条音节边）。超过同步阈值就交给后台，
        // 本帧先不出分段候选（整句候选与逐词候选照旧），算完再回主线程重新发布。
        if (buffer.length > SEGMENTED_PLAN_SYNC_DIGITS) {
            scheduleSegmentedPlan(buffer, generation)
            return null
        }
        val tracePlan = fixtureTimingActive()
        if (tracePlan) Trace.beginSection("v058 G63 publish.segmentPlan")
        try {
            return NineKeyPerf.timedMicros("publish.segmentPlan") {
                segmentedPlanCache.get(buffer, generation) { NineKeySentenceDecoder.computeSegmentedPlan(buffer, context, segmentReading) }
            }
        } finally {
            if (tracePlan) Trace.endSection()
        }
    }

    /** G76 ③：分段计划的小 LRU（数字串 + 词表代次）。只在主线程读写。 */
    private val segmentedPlanCache = NineKeySegmentedPlanCache()

    /**
     * 后台分段计划（G76 ①）：交给 [SEGMENT_DP_EXECUTOR]「最新优先」执行 —— 连打时还没开始的
     * 旧串直接被新串顶掉，只有最后一串真的算；任务开始时先复查 seq 与词表代次，过期直接返回。
     * 算完回主线程还要过 [NineKeyAsyncPlanGuard] 的第二道闸才写缓存/重发。
     */
    private fun scheduleSegmentedPlan(buffer: String, generation: Int) {
        if (buffer.length > NineKeyDpWiring.MAX_DIGITS_SYNC) return
        if (!NineKeyPrefs.dpSentences(context)) return
        val snapshot = NineKeyLexicon.current() ?: return
        val characters = NineKeyCharacters.current()
        SEGMENT_DP_EXECUTOR.submit(buffer) { seq ->
            // G76 ①：排队期间用户继续按键/词表热重载 —— 不跑 DP，直接放弃。
            if (!SEGMENT_DP_EXECUTOR.isLatest(seq)) return@submit
            if (generation != NineKeyLexicon.generation()) return@submit
            // G63：后台 DP 与主线程首帧必须分开统计。此前两者同名 publish.segmentPlan，
            // 真机上把 64ms 的背景样本混进了输入延迟的 p95，导致把后台 CPU 误读成按键卡顿。
            val plan = NineKeyPerf.timedMicros("bg.segmentPlan") {
                runCatching {
                    NineKeySegmentedCandidates.plan(
                        raw = buffer,
                        snapshot = snapshot,
                        charSource = { code -> characters?.entries(code).orEmpty() },
                        readingOf = { word -> segmentReading(word) },
                    )
                }.getOrElse { throwable ->
                    // 分段是增强项：词表在算的时候被换掉也不能崩键盘，退回「没有分段」。
                    if (throwable is kotlinx.coroutines.CancellationException) throw throwable
                    DebugBus.record(
                        DebugBus.Level.WARN,
                        "ninekey.segment.error",
                        "${throwable.javaClass.simpleName}: ${throwable.message}",
                    )
                    null
                }
            }
            host.post {
                val publish = NineKeyAsyncPlanGuard.shouldPublish(
                    requestSeq = seq,
                    currentSeq = SEGMENT_DP_EXECUTOR.latestSeq,
                    planBuffer = buffer,
                    currentBuffer = currentDigits(),
                    // 审计补丁 ②：同一个串也要确认词表没被热重载，否则旧 snapshot 的分段会用
                    // 已经不在表里的词。
                    planGeneration = generation,
                    currentGeneration = NineKeyLexicon.generation(),
                )
                if (publish) {
                    segmentedPlanCache.put(buffer, generation, plan)
                    if (host.isAttachedToWindow) publishLocalCandidates()
                }
            }
        }
    }
}
