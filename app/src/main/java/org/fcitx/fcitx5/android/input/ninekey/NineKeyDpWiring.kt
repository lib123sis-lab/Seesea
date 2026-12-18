/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyPerf
import kotlin.coroutines.coroutineContext

/**
 * 二.8：把整串九键输入接成「整句候选」的一层薄适配，供候选条在逐词候选之前展示。
 *
 * 职责只有三件事，全部是纯函数（不读 asset、不碰 Android 状态）：
 * 1. 把输入切成数字段 / 字母段（`5468426wo`、`wo5468426` 这类混输都支持）；
 * 2. 数字段交给 [NineKeyDpAlternatives] 做段级 top-k 组合（每个切分点最多 3 个词/字候选，
 *    每个位置保留 beam=3 条路径），得到最多 3 条整句（如 `5468426842674` → `今天天气`）；
 *    整串精确词条仍然优先，见 [NineKeyDpAlternatives] 的兼容规则；
 * 3. 字母段按简拼**精确**查词表（调用方传 `abbrev-letters.tsv` 的查询函数），不做前缀/模糊匹配。
 *
 * 任何一段无法解释时整条结果作废（返回空 + [Skip] 原因），调用方保持既有候选不变；因此
 * 「无可切分」只会退回现状，不会出现空候选条，也不会因为一条坏串影响逐词候选。
 *
 * 剪枝：词表最短词是两键一个音节，所以一段 N 位数字不可能由超过 N/2 个词诚实覆盖；
 * 该上限通过 [NineKeyDpSegmenter.Options.maxSegments] 交给 DP，避免把长串拆成单字汤。
 *
 * 同步预算：纯 DP 只对 ≤ [MAX_DIGITS_SYNC] 位的段同步计算；更长的段直接跳过（[Skip.TOO_LONG]），
 * 由调用方打点后回退，不在按键路径上跑长 DP。
 */
internal object NineKeyDpWiring {

    /** 同步 DP 的长度上限：16 位覆盖了已发布的最长整句条目（13 位），再长就回退。 */
    const val MAX_DIGITS_SYNC = 16

    /** 整句候选最多占 3 个 chip，其余位置留给逐词候选。 */
    const val MAX_SENTENCES = 3

    /** 整句候选最多保留的汉字数：九键整句只做常用短句兜底，长组合留给逐词候选。 */
    private const val MAX_SENTENCE_CHARS = 6

    /** 词表最短词数：九键表里最短的诚实覆盖是两键一个音节。 */
    const val MIN_WORD_DIGITS = 2

    /** 一条候选为什么没出现；[NONE] 表示成功产出。 */
    enum class Skip { NONE, DISABLED, BLANK, TOO_LONG, NO_TABLE, NO_COVER, NO_ABBREV }

    data class Result(val sentences: List<String>, val skip: Skip) {
        val isEmpty: Boolean get() = sentences.isEmpty()
    }

    /**
     * @param raw 用户输入（数字、字母或两者混排；空格/标点被当作分隔符忽略）
     * @param snapshot 已加载的九键词表；含数字段时不得为 null
     * @param charSource 单字表查询（`94264` → `想`），缺失时 DP 只用整词表
     * @param abbrevLookup 字母段 → 简拼词（按分数降序），九键侧传 `abbrev-letters.tsv` 的查询
     * @param enabled `nine_key_dp_sentences` 开关；关闭时不产出任何整句候选
     */
    /** 异步默认超时：一次按键周期内拿不到整句就不要它，宁可空。 */
    const val DEFAULT_ASYNC_TIMEOUT_MS = 200L

    /** 超时/异常埋点标签（[NineKeyPerf.recordMicros] 在 release 构建里是 no-op）。 */
    const val PERF_TIMEOUT = "dp.timeout"

    const val PERF_ERROR = "dp.error"

    fun sentences(
        raw: String,
        snapshot: NineKeyLexicon.Snapshot?,
        charSource: (String) -> List<String> = { emptyList() },
        abbrevLookup: (String) -> List<String> = { emptyList() },
        enabled: Boolean = true,
        maxSentences: Int = MAX_SENTENCES,
        maxDigits: Int = MAX_DIGITS_SYNC,
        wordScorer: ((String) -> Double)? = null,
    ): Result = compute(
        raw, snapshot, charSource, abbrevLookup, enabled, maxSentences, maxDigits, wordScorer, null
    )

    /**
     * 第 2 项欠账：整句 DP 的异步入口（键盘接线由 Lead 负责）。
     *
     * 语义与 [sentences] 完全一致——同样的切段、同样的 DP、同样的组合与裁剪，
     * 结果逐条相等且顺序一致；区别只在于计算跑在 [executor] 的单线程上，并且：
     * - 超过 [timeoutMs] 返回 `emptyList()`，记 [PERF_TIMEOUT]；
     * - 任务异常（含执行器已关闭的 `RejectedExecutionException`）返回 `emptyList()`，记 [PERF_ERROR]；
     * - 调用方协程被取消时继续抛 [CancellationException]（不吞取消）。
     *
     * 计算内部使用 [NineKeyDpSegmenter.threadScratch] 复用容器，不额外分配整套 DP 状态。
     */
    suspend fun sentencesAsync(
        raw: String,
        snapshot: NineKeyLexicon.Snapshot?,
        charSource: (String) -> List<String> = { emptyList() },
        abbrevLookup: (String) -> List<String> = { emptyList() },
        enabled: Boolean = true,
        maxSentences: Int = MAX_SENTENCES,
        maxDigits: Int = MAX_DIGITS_SYNC,
        timeoutMs: Long = DEFAULT_ASYNC_TIMEOUT_MS,
        wordScorer: ((String) -> Double)? = null,
        executor: NineKeyDpExecutor = NineKeyDpExecutor.shared,
    ): List<String> {
        if (!enabled) return emptyList()
        val startedAt = System.nanoTime()
        return try {
            val result = withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
                withContext(executor.dispatcher) {
                    compute(
                        raw, snapshot, charSource, abbrevLookup, enabled, maxSentences, maxDigits,
                        wordScorer, NineKeyDpSegmenter.threadScratch(),
                    ).sentences
                }
            }
            if (result == null) {
                // 先区分「超时」与「外部取消」：取消要透传，不能让上层以为只是慢。
                coroutineContext.ensureActive()
                NineKeyPerf.recordMicros(PERF_TIMEOUT, elapsedMicros(startedAt))
                emptyList()
            } else {
                result
            }
        } catch (cancelled: CancellationException) {
            // 执行器已关闭时，kotlinx 的 ExecutorCoroutineDispatcher 用 CancellationException
            // 表达「任务被拒绝」；只有调用方协程真的被取消时才透传，否则按异常回退空结果。
            coroutineContext.ensureActive()
            NineKeyPerf.recordMicros(PERF_ERROR, elapsedMicros(startedAt))
            emptyList()
        } catch (t: Throwable) {
            NineKeyPerf.recordMicros(PERF_ERROR, elapsedMicros(startedAt))
            emptyList()
        }
    }

    private fun elapsedMicros(startedAt: Long): Long =
        ((System.nanoTime() - startedAt) / 1_000L).coerceAtLeast(0L)

    private fun compute(
        raw: String,
        snapshot: NineKeyLexicon.Snapshot?,
        charSource: (String) -> List<String>,
        abbrevLookup: (String) -> List<String>,
        enabled: Boolean,
        maxSentences: Int,
        maxDigits: Int,
        wordScorer: ((String) -> Double)?,
        scratch: NineKeyDpSegmenter.ReusableScratch?,
    ): Result {
        if (!enabled) return Result(emptyList(), Skip.DISABLED)
        val runs = splitRuns(raw)
        if (runs.isEmpty()) return Result(emptyList(), Skip.BLANK)
        if (runs.any { it.digits && it.text.length > maxDigits }) {
            return Result(emptyList(), Skip.TOO_LONG)
        }
        if (runs.any { it.digits } && snapshot == null) {
            return Result(emptyList(), Skip.NO_TABLE)
        }
        val cap = maxSentences.coerceIn(1, MAX_SENTENCES)
        val parts = ArrayList<List<Pair<String, Double>>>(runs.size)
        for (run in runs) {
            val words = if (run.digits) {
                digitAlternatives(run.text, snapshot, charSource, scratch, wordScorer)
            } else {
                abbrevAlternatives(run.text, abbrevLookup, cap)
            }
            if (words.isEmpty()) {
                return Result(emptyList(), if (run.digits) Skip.NO_COVER else Skip.NO_ABBREV)
            }
            parts += words.map { it to (wordScorer?.invoke(it) ?: 0.0) }
        }
        // 段与段的笛卡尔积 + 词级 LM 打分：每段保留前几条（DP 整句 + 词表精确词），
        // 组合后按 wordScorer 的分数从高到低取前 cap 条，避免只给一种切分。
        var composed = listOf("" to 0.0)
        for (alternatives in parts) {
            val next = ArrayList<Pair<String, Double>>(minOf(composed.size * alternatives.size, cap * 4))
            for ((prefix, base) in composed) {
                for ((suffix, bump) in alternatives) next += (prefix + suffix) to (base + bump)
            }
            next.sortByDescending { it.second }
            composed = if (next.size > cap * 4) ArrayList(next.subList(0, cap * 4)) else next
        }
        val seen = LinkedHashSet<String>()
        val ordered = ArrayList<String>(cap)
        // 每个汉字至少要吃掉一个数字；比数字串还长的组合是切分错误的产物（如 6364636432 →
        // 「南风你好吗丹麦国防部」），不能进候选条。
        val maxChars = minOf(raw.count { it in '2'..'9' }, MAX_SENTENCE_CHARS)
        for ((sentence, _) in composed) {
            if (sentence.isBlank() || !seen.add(sentence)) continue
            if (maxChars > 0 && sentence.codePointCount(0, sentence.length) > maxChars) continue
            ordered += sentence
            if (ordered.size >= cap) break
        }
        return Result(ordered, Skip.NONE)
    }

    private data class Run(val digits: Boolean, val text: String)

    private fun splitRuns(raw: String): List<Run> {
        val text = raw.lowercase()
        val out = ArrayList<Run>(4)
        var index = 0
        while (index < text.length) {
            val first = text[index]
            val digits = first in '2'..'9'
            val letter = first in 'a'..'z'
            if (!digits && !letter) {
                index++
                continue
            }
            val start = index
            while (index < text.length) {
                val next = text[index]
                if (digits && next in '2'..'9') index++ else if (letter && next in 'a'..'z') index++ else break
            }
            out += Run(digits, text.substring(start, index))
        }
        return out
    }

    private fun digitAlternatives(
        digits: String,
        snapshot: NineKeyLexicon.Snapshot?,
        charSource: (String) -> List<String>,
        scratch: NineKeyDpSegmenter.ReusableScratch? = null,
        wordScorer: ((String) -> Double)? = null,
    ): List<String> {
        // 一个键说明不了一句完整的话（也只会命中 T2 单键字符页），交给既有路径。
        if (digits.length < MIN_WORD_DIGITS) return emptyList()
        if (snapshot == null) return emptyList()
        // P0-1：段级 top-k 组合。每个切分点保留最多 3 个词/字候选，每个位置保留前 3 条路径，
        // 最后按总分会出前 3 句；整串精确词条仍走快速路径（见 NineKeyDpAlternatives 的兼容规则）。
        return NineKeyDpAlternatives.sentences(
            digits = digits,
            snapshot = snapshot,
            charSource = charSource,
            limit = MAX_SENTENCES,
            wordScore = { word -> wordScorer?.invoke(word) ?: 0.0 },
            scratch = scratch,
        )
    }

    private fun abbrevAlternatives(
        letters: String,
        abbrevLookup: (String) -> List<String>,
        limit: Int,
    ): List<String> = abbrevLookup(letters)
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(limit)
        .toList()
}
