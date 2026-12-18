/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon

/**
 * 段级 top-k：对每个数字切分点保留最多 3 个词/字候选，再按 DP 分数做 beam=3 的组合，
 * 给出最多 3 条能覆盖整串的整句候选（P0-1）。
 *
 * 与 [NineKeyDpSegmenter] 的关系：
 * - 前者只回溯**一条**最优路径；这里在每个 `(start, end)` 上保留多条候选，并在每个位置保留
 *   前 [MAX_BEAM] 条部分路径，因此同一个数字串的不同切分可以同时出现在结果里
 *   （例如 `2874443654543` → 不是很/礼节、不是很/李诫、不是很/理解）。
 * - 打分沿用 [NineKeyDpSegmenter.Options]：每个候选按来源给 `source * 位数`，每段再扣
 *   [NineKeyDpSegmenter.Options.segmentPenalty]，所以长词天然赢过单字拼凑。整串词条的
 *   常长度顺序由 [wholeRunRank] 控制，不靠改总分。
 * - 覆盖预算沿用接线层的老规则：一段 N 位数字最多由 `N / 2` 个词诚实地覆盖
 *   （表里最短的词占两位），超过预算的路径直接丢弃。
 *
 * 兼容规则（`NineKeyDpWiringTest` 的既有契约）：如果整串本身就是 `t9-full` 的一条精确词条，
 * 只返回这些整串词条，不再发散出低分的切分。否则 `5468426842674` 会额外得到
 * 奇偶/好天气 之类的噪声，破坏「整句精确命中优先」的既有行为。
 *
 * 纯函数：不读 asset、不碰 Android 状态、无协程；异常一律返回空列表，调用方保持既有候选。
 */
internal object NineKeyDpAlternatives {

    /** 与接线层一致：一次最多给 3 条整句。 */
    const val MAX_SENTENCES = 3

    /** 每个位置保留的部分路径数。 */
    const val MAX_BEAM = 3

    /** 单个切分段最多覆盖的数字位数（13 位的整句词条仍能作为一段）。 */
    const val MAX_WORD_DIGITS = 16

    /**
     * G116：为什么 (b) 不是「同一位置只保留 N 个不同 lastWord」。
     *
     * 任务建议的 `(pos,lastWord)` top-N 先按 N=3 实现过，实测（真实词表，见
     * [NineKeyDpOutlierTest]）会改变输出：beam 本来就是 3、每个位置末尾又会 `prune` 到 3
     * 条文本，所以「按 lastWord 取 3 个」必然换掉一部分保留项 —— `546842` 同分并列时的首
     * 候选从「几乎每天盖茨」变成「几乎每天工厂」，16 位串（`5468426842674546`）还会冒出基线
     * 里没有的候选。N=6 也救不了：每个位置 prune 之后 bucket 最多 3 条，第 4–6 个 lastWord
     * 立刻就被裁掉，等于没开。这与交付要求「输出是基线子集、首候选不变」冲突。
     *
     * 所以这里用**严格支配**的等价形式：入桶前先判断「注定进不了 beam 吗」，是就不构造
     * [State]（省掉一次 `text` 字符串拼接）；判定条件与旧 `prune` 的丢弃条件等价，见
     * [canDropBeforeBuild]。基线会剪掉的我们也剪，基线保留的我们也保留，保留集合与旧
     * `prune` 逐位相同，因此输出逐字不变，只省掉了 4–6 倍的 State 构造。
     * 同一 `(pos,lastWord)` 的低分路径只要还进得了 beam 就照旧保留 —— 它是不同文本的候选
     * 句子，删了才会丢第 2/3 条。
     */

    /**
     * G116 诊断计数：最近一次 [sentences] 的展开规模。只在单测与性能排查里读，
     * 正常输入路径只多写 5 个 Int，不参与排序、不影响结果。
     *
     * 真机 `dp.sentence p95=21.14ms`（连打 22 键）的归因：16 位串有 136 个数字跨度，
     * 每个跨度固定查 `t9-index`/`t9-full`/`t9-abbrev` 三张表 + 一次单字表，并对最多
     * 3 个词候选各调一次语言模型；每个跨度再对每个存活路径（≤3）× 候选（≤6）构造
     * 一个带 `text` 字符串拼接的 [State]，末尾还有 O(n²) 次 `prune`（每次 sort+HashSet）。
     */
    internal object NineKeyDpSentenceStats {

        /** 枚举过的 `(position, len)` 数字跨度数（自适应宽度直接减少它）。 */
        @Volatile
        var lastEdgeProbes: Int = 0

        /** 展开过的部分路径数（各 position 的 bucket 大小之和）。 */
        @Volatile
        var lastLiveStates: Int = 0

        /** 考虑过的 `(state, candidate)` 转移数（含随后被剪掉的）。 */
        @Volatile
        var lastTransitions: Int = 0

        /** 真正 `new State(...)` 的次数；lastWord 记忆化直接减少它。 */
        @Volatile
        var lastStatesBuilt: Int = 0

        /** 被 `(position, lastWord)` 记忆化丢掉的转移数。 */
        @Volatile
        var lastDroppedTransitions: Int = 0

        internal fun reset() {
            lastEdgeProbes = 0
            lastLiveStates = 0
            lastTransitions = 0
            lastStatesBuilt = 0
            lastDroppedTransitions = 0
        }

        internal fun record(
            edgeProbes: Int,
            liveStates: Int,
            transitions: Int,
            statesBuilt: Int,
            dropped: Int,
        ) {
            lastEdgeProbes = edgeProbes
            lastLiveStates = liveStates
            lastTransitions = transitions
            lastStatesBuilt = statesBuilt
            lastDroppedTransitions = dropped
        }
    }

    private val options = NineKeyDpSegmenter.Options()

    /**
     * 一个切分段内的候选词。
     *
     * [char] 表示它来自单字读音表；[strong] 表示它来自 t9 词表（index/full），是「读得出来
     * 的词」而不是单字或简拼伪词。G75：整句质量门按 [strong] 统计弱段数，[lmScore] 是段分
     * （每段只查一次语言模型，供排序和平均分门共用）。
     */
    private class Candidate(
        val word: String,
        val weight: Double,
        val char: Boolean,
        val strong: Boolean,
    ) {
        var lmScore: Double = 0.0
    }

    private fun candidate(word: String, weight: Double, char: Boolean, strong: Boolean) =
        Candidate(word, weight, char, strong)

    /** 九键整句里单个词的最长字数：更长的生僻词会按 weight*位数 压过正常短语。 */
    private const val MAX_WORD_CHARS = 4

    private val WORD_LIMIT = minOf(3, options.wordsPerSegment)
    private val CHAR_LIMIT = 3

    /**
     * @param digits 纯数字串（`2`..`9`）；混排输入由接线层先切段
     * @param snapshot 已加载的词表；为 null 时返回空
     * @param charSource 单字读音查询（`94264` → `想`），与 DP 共用
     * @param limit 最多返回几条（1..[MAX_SENTENCES]）
     * @param beam 每个位置保留的路径数（1..[MAX_BEAM]）
     * @param scratch 可选复用容器；与 [NineKeyDpSegmenter.segment] 共用同一份即可
     * @param adaptiveWidth G116：digits ≥13 时按 [NineKeyAdaptiveWidth] 收窄单段最大位数。
     *   只影响「跑 DP」的情况，整串精确命中仍在展开前返回。默认开；单测传 false 做 A/B。
     * @param pruneBeforeBuild G116：入桶前先判「能不能进 beam」，进不了的转移不构造 State
     *   （同一 `(pos,lastWord)` 的低分路径因此自然落选）。保留集合与旧 prune 一致。
     *   默认开；单测传 false 做 A/B。
     */
    fun sentences(
        digits: String,
        snapshot: NineKeyLexicon.Snapshot?,
        charSource: (String) -> List<String> = { emptyList() },
        limit: Int = MAX_SENTENCES,
        beam: Int = MAX_BEAM,
        wordScore: (String) -> Double = { 0.0 },
        scratch: NineKeyDpSegmenter.ReusableScratch? = null,
        adaptiveWidth: Boolean = true,
        pruneBeforeBuild: Boolean = true,
    ): List<String> {
        if (snapshot == null) return emptyList()
        if (digits.length < 2 || digits.length > MAX_WORD_DIGITS) return emptyList()
        if (digits.any { it !in '2'..'9' }) return emptyList()
        val cap = limit.coerceIn(1, MAX_SENTENCES)
        val width = beam.coerceIn(1, MAX_BEAM)
        return runCatching {
            decode(digits, snapshot, charSource, cap, width, wordScore, scratch, adaptiveWidth, pruneBeforeBuild)
        }
            .getOrDefault(emptyList())
    }

    private fun decode(
        digits: String,
        snapshot: NineKeyLexicon.Snapshot,
        charSource: (String) -> List<String>,
        cap: Int,
        width: Int,
        wordScore: (String) -> Double,
        scratch: NineKeyDpSegmenter.ReusableScratch?,
        adaptiveWidth: Boolean,
        pruneBeforeBuild: Boolean,
    ): List<String> {
        val n = digits.length
        NineKeyDpSentenceStats.reset()
        // 整串精确词条优先：这是「今天天气」这类整句条目的既有快速路径，也避免把精确命中
        // 稀释成一堆低分切分。
        val whole = ArrayList<String>(cap)
        snapshot.full.appendExact(digits, whole, null, cap)
        if (whole.isEmpty()) {
            // 简拼表按首字母建键，个别整串词条只落在 index 层（full 表没有读音行）。
            // 只有「字数 × 2 ≤ 位数」的词才可能是整串全拼，其余是缩写键伪词，不能当整句返回。
            val indexWhole = ArrayList<String>(cap)
            snapshot.index.appendWords(digits, indexWhole, cap)
            for (word in indexWhole) {
                if (word.isEmpty()) continue
                if (word.length * 2 > n) continue
                whole.add(word)
            }
        }
        if (whole.isNotEmpty()) {
            val seen = HashSet<String>(whole.size * 2)
            // 整串词条也可能很长（`也说不定吧` 之类）。真机反馈：六字词顶掉「也是服了」这种
            // 3–4 字整串。这里按「3–4 字 → 2 字 → 5 字 → 更长」排序，同档保持词表原序，
            // 保证常用长度的整串词先出现，长词仍保留但不抢第一位。
            val picked = ArrayList<String>(whole.size)
            for (word in whole) {
                if (word.isEmpty() || word.length > n) continue
                if (seen.add(word)) picked.add(word)
            }
            // 同档必须保持词表原序（表已按词频排好）：不能再按字典序重排，否则
            // 「无语」「喜欢」会被「污物」「吸管」这类同码词挤掉。
            picked.sortWith(compareBy<String> { wholeRunRank(it) })
            return picked.take(cap)
        }

        // G116：digits ≥13 时按 [NineKeyAdaptiveWidth] 收窄单段最大位数，和分段计划用同一套
        // 阈值（≤8 位 16、9–12 位 10、≥13 位 9）。13 位的整句词条仍由上面的整串快速路径
        // 命中，这里收窄的只是「跑 DP 时」的长度上限：16 位串的跨度枚举从 136 降到 108。
        val maxSegmentDigits = if (adaptiveWidth) {
            minOf(MAX_WORD_DIGITS, NineKeyAdaptiveWidth.maxSegmentDigits(n))
        } else {
            MAX_WORD_DIGITS
        }
        val budget = (n / 2).coerceAtLeast(1)
        val buckets = Array(n + 1) { ArrayList<State>(width * 4) }
        buckets[0].add(
            State(
                score = 0.0, segments = 0, chars = 0, charOnly = true,
                prev = null, word = "", weakSegments = 0, scoreSum = 0.0, firstSpan = 0
            )
        )

        // G116 诊断计数（见 [NineKeyDpSentenceStats]）。
        var edgeProbes = 0
        var liveStates = 0
        var transitions = 0
        var statesBuilt = 0
        var dropped = 0

        val wordBuffer = scratch?.words ?: ArrayList<String>(WORD_LIMIT * 2)
        val candidates = ArrayList<Candidate>(WORD_LIMIT + CHAR_LIMIT)
        for (position in 0 until n) {
            val states = buckets[position]
            if (states.isEmpty()) continue
            liveStates += states.size
            val maxLen = minOf(n - position, maxSegmentDigits)
            for (len in 1..maxLen) {
                edgeProbes++
                val span = digits.substring(position, position + len)
                collectCandidates(span, snapshot, charSource, wordBuffer, candidates)
                // 同码同分的词靠词频分先后：`54543` 的 礼节/理解 不该由词表行序决定。
                // G75：语言模型每段只查一次，排序与「平均段分」门共用这次结果。
                for (candidate in candidates) {
                    if (!candidate.char) candidate.lmScore = wordScore(candidate.word)
                }
                candidates.sortWith(
                    compareByDescending<Candidate> { it.weight }
                        .thenByDescending { if (it.char) 0.0 else it.lmScore }
                )
                if (candidates.isEmpty()) continue
                val target = buckets[position + len]
                for (state in states) {
                    if (state.segments >= budget) continue
                    for (candidate in candidates) {
                        val chars = state.chars + candidate.word.length
                        if (chars > n) continue
                        transitions++
                        val score = state.score + candidate.weight * len - options.segmentPenalty
                        val firstSpan = if (state.segments == 0) len else state.firstSpan
                        // G116：注定进不了 beam 的转移不构造 State（省一次 text 拼接 + 一次
                        // 列表扩容）。判定条件与旧 prune 的丢弃条件等价，见 [canDropBeforeBuild]。
                        if (pruneBeforeBuild && canDropBeforeBuild(target, score, firstSpan, width)) {
                            dropped++
                            continue
                        }
                        statesBuilt++
                        val next = State(
                            score = score,
                            segments = state.segments + 1,
                            chars = chars,
                            charOnly = state.charOnly && candidate.char,
                            prev = state,
                            word = candidate.word,
                            // G75：词表词算强段；单字与简拼伪词算弱段，平均分只统计强段的
                            // 语言模型分（单字的分没有句子层面的意义）。
                            weakSegments = state.weakSegments + if (candidate.strong) 0 else 1,
                            scoreSum = state.scoreSum + if (candidate.char) 0.0 else candidate.lmScore,
                            // 首段越长，「最早就切出了一个完整词」的路径越可信；同分剪枝时用它做平局。
                            firstSpan = firstSpan,
                        )
                        target.add(next)
                    }
                }
            }
            for (end in position + 1..n) prune(buckets[end], width)
        }
        NineKeyDpSentenceStats.record(edgeProbes, liveStates, transitions, statesBuilt, dropped)

        val finals = buckets[n]
        if (finals.isEmpty()) return emptyList()
        finals.sortWith(BY_SCORE_DESC)
        val seen = HashSet<String>(finals.size * 2)
        val out = ArrayList<String>(cap)
        for (state in finals) {
            val segments = state.segments
            if (segments <= 0) continue
            // G75 质量门：段数、弱段、平均段分任一条不满足就直接丢弃，不再当整句候选。
            if (!NineKeyQualityGate.acceptsSentence(n, segments, state.weakSegments, state.scoreSum / segments)) {
                continue
            }
            // 全单字拼出的长串是「打字练习」而不是句子，和 DP 的护栏保持一致。
            if (state.charOnly && state.chars > options.maxCharOnlyWordLength) continue
            val text = buildText(state)
            if (text.isEmpty() || text.length > n) continue
            if (!seen.add(text)) continue
            out += text
            if (out.size >= cap) break
        }
        return out
    }

    /**
     * G116：入桶前的廉价排名门 —— 「这条转移注定进不了最终 beam 吗？」
     *
     * bucket 已满（≥ [width] 条）且**文本互异**时，若新转移排在所有现有条目之后，它一定进不了
     * 前 [width] 条不同文本，于是可以直接丢弃、连 [State] 都不构造（也就不做 `text` 字符串
     * 拼接）。零分配、不拼字符串。
     *
     * 两个必须同时成立的前提，少一个就不安全：
     * 1. **文本互异**：旧 [prune] 只在 `size > width` 时才按文本去重，恰好 `size == width`
     *    的桶可能含重复文本；而 [prune] 去重后会「继续往后补位」，把重复文本占掉的名额让给
     *    排名更靠后的条目。此时“排不进前 width”不再蕴含“一定被丢”。
     * 2. **能排进前 [width]**：同分时按 `firstSpan` 比较，与 [BY_SCORE_DESC] 同口径。
     *
     * 同一 `(pos,lastWord)` 的低分路径正因为第 2 条自然落选（同 lastWord 的高分路径若在桶里，
     * 低分那条必然排在它后面）；但不同 lastWord 的低分路径只要能进 beam 就照旧保留 —— 它是
     * 另一条候选句子，删了才会丢第 2/3 条。
     */
    private fun canDropBeforeBuild(
        target: List<State>,
        score: Double,
        firstSpan: Int,
        width: Int,
    ): Boolean {
        if (target.size < width) return false
        for (i in target.indices) {
            for (j in i + 1 until target.size) {
                if (target[i].text == target[j].text) return false
            }
        }
        for (state in target) {
            if (ranksBefore(score, firstSpan, state)) return false
        }
        return true
    }

    /** 与 [BY_SCORE_DESC] 同口径：分数高者先；同分时首段更长者先。 */
    private fun ranksBefore(score: Double, firstSpan: Int, other: State): Boolean =
        score > other.score || (score == other.score && firstSpan > other.firstSpan)

    /**
     * 填一个 `(start, end)` 段内的候选：`t9-full` 精确词 → `t9-index` 精确词（读音形状过滤）
     * → `t9-abbrev` 精确键 → 单字读音。词候选最多 [WORD_LIMIT] 个，字候选最多 [CHAR_LIMIT] 个。
     *
     * 容器全部由调用方复用：[wordBuffer] 跨段清空重用，[candidates] 同样复用，
     * 单次按键不产生「大数组」级别的分配。
     */
    private fun collectCandidates(
        span: String,
        snapshot: NineKeyLexicon.Snapshot,
        charSource: (String) -> List<String>,
        wordBuffer: MutableList<String>,
        candidates: MutableList<Candidate>,
    ) {
        candidates.clear()
        var words = 0

        fun add(word: String, weight: Double, char: Boolean, strong: Boolean): Boolean {
            if (word.isEmpty()) return false
            // 九键整句只收 2-4 字的常用词：更长的生僻词按 weight*位数 会压过正常短语。
            if (!char && word.codePointCount(0, word.length) > MAX_WORD_CHARS) return false
            for (i in candidates.indices) if (candidates[i].word == word) return false
            candidates.add(candidate(word, weight, char, strong))
            return true
        }

        // 同一切分段里先收 index（常用词）：`54543` 的 理解 要排在 full 表的长尾 礼节 前面，
        // 分数相同的时候靠发现顺序决定最终候选，这样整句不会先被生僻词占位。
        wordBuffer.clear()
        if (snapshot.index.appendWords(span, wordBuffer, WORD_LIMIT) > 0) {
            NineKeyReadingShape.keepExact(wordBuffer, span, snapshot.full)
            for (word in wordBuffer) {
                if (words >= WORD_LIMIT) break
                if (add(word, options.indexScore, false, true)) words++
            }
        }

        if (words < WORD_LIMIT) {
            wordBuffer.clear()
            if (snapshot.full.appendExact(span, wordBuffer, null, WORD_LIMIT) > 0) {
                for (word in wordBuffer) {
                    if (words >= WORD_LIMIT) break
                    if (add(word, options.fullScore, false, true)) words++
                }
            }
        }

        if (words < WORD_LIMIT) {
            wordBuffer.clear()
            if (snapshot.abbrev.appendWords(span, wordBuffer, WORD_LIMIT) > 0) {
                for (word in wordBuffer) {
                    if (words >= WORD_LIMIT) break
                    if (add(word, options.abbrevScore, false, false)) words++
                }
            }
        }

        var chars = 0
        for (word in charSource(span)) {
            if (word.length != 1) continue
            if (!add(word, options.charScore, true, false)) continue
            if (++chars >= CHAR_LIMIT) break
        }
    }

    /**
     * 每个位置只保留前 [width] 条路径：按 [BY_SCORE_DESC] 排序（同分时首段更长优先），
     * 再按已拼出的文本去重，避免同一句话的不同切分挤占 beam。
     */
    private fun prune(bucket: MutableList<State>, width: Int) {
        if (bucket.size <= width) return
        bucket.sortWith(BY_SCORE_DESC)
        val seen = HashSet<String>(bucket.size * 2)
        var write = 0
        for (read in bucket.indices) {
            val state = bucket[read]
            if (!seen.add(state.text)) continue
            bucket[write++] = state
            if (write >= width) break
        }
        while (bucket.size > write) bucket.removeAt(bucket.size - 1)
    }

    private fun buildText(state: State): String {
        val words = ArrayList<String>(state.segments)
        var cursor: State? = state
        while (cursor != null && cursor.word.isNotEmpty()) {
            words.add(cursor.word)
            cursor = cursor.prev
        }
        if (words.isEmpty()) return ""
        val builder = StringBuilder(words.size * 2)
        for (i in words.indices.reversed()) builder.append(words[i])
        return builder.toString()
    }

    /** 一条从 0 到当前位置的部分路径。 */
    private class State(
        val score: Double,
        val segments: Int,
        val chars: Int,
        val charOnly: Boolean,
        val prev: State?,
        val word: String,
        /** G75 弱段数：单字段 + 简拼伪词段；整句质量门据此判断这条拼句是否可信。 */
        val weakSegments: Int,
        /** G75 强段语言模型分之和；除以段数得到平均段分。 */
        val scoreSum: Double,
        /** 首段占用的数字位数；同分时越长越优先，见 [BY_SCORE_DESC]。 */
        val firstSpan: Int,
    ) {
        /** 已拼出的整句文本；用于 beam 内去重和最终返回，避免每次回溯。 */
        val text: String = if (prev == null) "" else prev.text + word
    }

    /**
     * 整串词条的展示优先级：3–4 字（最常见的口语短语长度）最前，其次 2 字，再次 5 字，
     * 更长的整串词排最后。同档内保持词表原序（表已按词频排好）。
     */
    internal fun wholeRunRank(word: String): Int = when (word.length) {
        3, 4 -> 0
        2 -> 1
        5 -> 2
        else -> 3
    }

    /**
     * 分数降序；同分时首段更长的路径优先（最长匹配偏置）。
     *
     * 九键整句的总分是各段 `weight * 位数 - segmentPenalty` 之和，像 `shifouhaoyong`
     * 这类串会同时出现「是否(6) + 好用(7)」和「其根(5) + 天纵(8)」两种同分切分。
     * 若只按分数、同分保持发现顺序，先展开的短首段会占满每位置 3 条 beam，
     * 把后面才出现的正确长词挤出候选（历史 bug：`7443684269664` 只有 其根*）。
     */
    private val BY_SCORE_DESC = Comparator<State> { left, right ->
        val byScore = right.score.compareTo(left.score)
        if (byScore != 0) byScore else right.firstSpan.compareTo(left.firstSpan)
    }
}
