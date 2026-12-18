/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon

/**
 * G100：九键超长串的「单段自适应宽度」。
 *
 * 单段宽度（[NineKeyDpSegmenter.Options.maxSegmentDigits]）原来固定 16 位：一条 16 位串每层
 * 都要枚举约 16 条 `(start, len)` 边，其中大部分是「3–4 个音节写成一整段」的长词探路——13 位
 * 以上串里这些长边几乎不可能命中整词，却照样要查表、占 DP 时间。这里按整条数字串长度分档
 * 收窄「一段最多几个音节」：
 *
 * | 串长 | 每段最多音节 | 单段数字上限 |
 * | --- | --- | --- |
 * | ≤8 | 3 | 16（沿用既有宽度） |
 * | 9–12 | 2 | 10 |
 * | ≥13 | 2 | 9（只留 9 位以内整词） |
 *
 * 数字上限按「一个音节 3–6 位」折算并留余量：2 音节 10 位、长档 9 位。长档没有压到 7 位
 * （1 个 6 位音节 + 1 位余量）是因为要保住已有的多字词整段切分：`347494264`（第七章）这类
 * 9 位词条若被拆开，`9333347494264` 会从「夜的|第七章」变成三段，九键用户「先上屏夜的再点
 * 第」的路径就没了（`NineKeyHeadCharChipTest` 锁的就是它）。9 位上限已经能砍掉 10–16 位的
 * 长词探路：实测 `9694264244326`（13 位）的 `(start,len)` 探路 79 → 72 条（−9%），
 * `5468426842674546`（16 位）121 → 99 条（−18%）。
 * 短串保留 16 位，已发布的最长整句条目（13 位「今天天气」）因此不受影响。
 *
 * 阈值集中在这里，调参只改本对象；收窄只发生在 [NineKeyDpSegmenter.Options.adaptiveWidth]
 * 打开时（分段候选 `segmentPlan` 打开，历史 `segment()` 调用不变）。
 */
internal object NineKeyAdaptiveWidth {

    /** 短串上界：≤8 位维持既有 16 位单段宽度。 */
    const val SHORT_RUN_MAX_DIGITS = 8

    /** 中串上界：9–12 位收窄到 2 音节/段。 */
    const val MEDIUM_RUN_MAX_DIGITS = 12

    /** 三档各自的「每段最多音节数」（便于对照需求，不参与计算）。 */
    const val SHORT_MAX_SYLLABLES = 3
    const val MEDIUM_MAX_SYLLABLES = 2
    const val LONG_MAX_SYLLABLES = 2

    /** 三档各自的单段数字上限；短档与 [NineKeyDpSegmenter.Options.maxSegmentDigits] 默认值一致。 */
    const val SHORT_SEGMENT_DIGITS = 16
    const val MEDIUM_SEGMENT_DIGITS = 10
    const val LONG_SEGMENT_DIGITS = 9

    /** 按整条数字串长度取单段宽度；长度非正时按短串处理。 */
    fun maxSegmentDigits(runDigits: Int): Int = when {
        runDigits <= SHORT_RUN_MAX_DIGITS -> SHORT_SEGMENT_DIGITS
        runDigits <= MEDIUM_RUN_MAX_DIGITS -> MEDIUM_SEGMENT_DIGITS
        else -> LONG_SEGMENT_DIGITS
    }
}

/**
 * G100 诊断：最近一次 [NineKeyDpSegmenter.segment] 的 DP 展开量。
 *
 * 只写两个 Int（每次调用末尾各写一次），正常输入法路径的开销可以忽略；单测据此断言
 * 「长串收窄后 DP 枚举的状态转移变少」，不依赖真机计时。
 */
internal object NineKeyDpStats {

    /** 有可行路径的 `(pos, used)` 状态数。 */
    @Volatile
    var lastLiveStates: Int = 0

    /** 展开的 `(pos, used, len)` 状态转移边数：单段宽度收窄直接减少它。 */
    @Volatile
    var lastEdgeProbes: Int = 0
}

/**
 * Whole-run dynamic-programming segmentation for long nine-key sentences (二.8 长句纠错).
 *
 * [NineKeySegmenter] beams over pinyin syllables; this class instead covers the digit run with
 * *words*. A transition consumes 1..[Options.maxSegmentDigits] digits and is backed, in priority
 * order, by `t9-full` exact words, `t9-index` exact keys, `t9-abbrev` full keys and single
 * characters from `t9-chars`. `t9-all` prefix walking is only a last-resort fallback: at most
 * [Options.maxPrefixSegments] transitions may come from it.
 *
 * A per-segment penalty stops the path from sprinkling one-character pieces over a phrase, so
 * `9694264244326` resolves to `我想 | 吃饭` rather than `我 | 想 | 吃 | 饭`. If the best cover is
 * nothing but single characters and would spell an implausibly long string, [segment] returns an
 * empty list: the caller then keeps the greedy syllable segmentation it already had.
 *
 * This is a pure function over an already loaded [NineKeyLexicon.Snapshot]; it never touches
 * assets or Android state, so it can run on the main thread between candidate publications.
 */
internal object NineKeyDpSegmenter {

    /** Which table produced a cover piece. */
    enum class Source { FULL, INDEX, ABBREV, PREFIX, CHARS, FALLBACK }

    /** One cover of a digit sub-run: the digits it consumes, its words, its score and its origin. */
    data class Segment(
        val digits: String,
        val words: List<String>,
        val score: Double,
        val source: Source,
    ) {
        val word: String get() = words.firstOrNull().orEmpty()
    }

    data class Options(
        // 16 keeps the longest shipped multi-character entry (13 digits, e.g.
        // 5468426842674 = 今天天气) reachable as a single segment; 12 clipped it.
        val maxSegmentDigits: Int = 16,
        val wordsPerSegment: Int = 4,
        val segmentPenalty: Double = 0.9,
        // Per-digit confidence for the best table that covers a segment. Longer covers win by
        // digits consumed, so a 4-character phrase beats "two-character + two-character" splits.
        val fullScore: Double = 1.0,
        val indexScore: Double = 0.95,
        val abbrevScore: Double = 0.9,
        val charScore: Double = 0.55,
        val prefixScore: Double = 0.7,
        val maxPrefixSegments: Int = 2,
        val maxCharOnlyWordLength: Int = 7,
        // 二.8 pruning: the shortest entry in the shipped tables is one two-key syllable, so a run
        // of N digits can never be honestly covered by more than N/2 words. Callers that mix in
        // abbreviation runs pass the budget they can prove; the default keeps every cover.
        val maxSegments: Int = Int.MAX_VALUE,
        // G100: 打开后按整串长度自适应收窄单段宽度（见 [NineKeyAdaptiveWidth]）。默认关闭，
        // 保持 [segment] 的历史行为；分段候选（`NineKeySegmentedCandidates.plan`）显式打开。
        val adaptiveWidth: Boolean = false,
    )

    private const val NEGATIVE = -1.0e9

    /**
     * 第 2 项欠账（DP 异步化）：一次 [segment] 调用内部要反复用到的临时容器。
     *
     * 只复用「可清空」的容器（词列表、查表缓冲、段缓存），**不复用** [Segment] 本身：
     * [Segment.words] 在构造时就复制成独立列表，否则下一次调用会改写上一次的返回值。
     * 线程不安全，按线程持有；异步路径用 [threadScratch] 取当前线程的那一份。
     */
    class ReusableScratch {
        internal val words = ArrayList<String>(64)
        internal val scratch = ArrayList<String>(32)
        internal val cache = HashMap<String, Segment?>(128)

        /** 每次 [segment] 入口清空；之后容器可一直复用。 */
        fun reset() {
            words.clear()
            scratch.clear()
            cache.clear()
        }

        /** 测试/诊断：确认没有残留引用，容器可安全借给下一次调用。 */
        fun isClean(): Boolean =
            words.isEmpty() && scratch.isEmpty() && cache.isEmpty()
    }

    private val scratchByThread = ThreadLocal.withInitial { ReusableScratch() }

    /** 当前线程的可复用缓冲（DP 执行器的单线程会一直复用同一份）。 */
    fun threadScratch(): ReusableScratch = scratchByThread.get()

    /**
     * Segment [digits] into the highest-scoring word cover, best first (left to right).
     *
     * @param snapshot lexicon tables; callers pass `NineKeyLexicon.current()` when loaded
     * @param charSource single characters for a full-pinyin digit run (`94264` -> `想`), usually
     *   [org.fcitx.fcitx5.android.input.candidates.NineKeyCharacters.current]`?.entries`
     * @return an empty list when no trustworthy cover exists (keep the existing segmentation)
     */
    fun segment(
        digits: String,
        snapshot: NineKeyLexicon.Snapshot,
        charSource: (String) -> List<String> = { emptyList() },
        options: Options = Options(),
        scratch: ReusableScratch? = null,
    ): List<Segment> {
        val n = digits.length
        NineKeyDpStats.lastLiveStates = 0
        NineKeyDpStats.lastEdgeProbes = 0
        if (n == 0) return emptyList()
        scratch?.reset()
        val budget = options.maxPrefixSegments + 1
        // G100：整串越长，单段允许的数字越少（≤8 位不变，9–12 位 10，≥13 位 9）。
        val maxSegmentDigits = if (options.adaptiveWidth) {
            minOf(options.maxSegmentDigits, NineKeyAdaptiveWidth.maxSegmentDigits(n))
        } else {
            options.maxSegmentDigits
        }
        var liveStates = 0
        var edgeProbes = 0

        /** 出口统一记诊断计数，覆盖正常返回和四种拒绝路径。 */
        fun finish(result: List<Segment>): List<Segment> {
            NineKeyDpStats.lastLiveStates = liveStates
            NineKeyDpStats.lastEdgeProbes = edgeProbes
            return result
        }

        // State = (digit position, prefix transitions used so far).
        val best = Array(n + 1) { DoubleArray(budget) { NEGATIVE } }
        val backPos = Array(n + 1) { IntArray(budget) { -1 } }
        val backUsed = Array(n + 1) { IntArray(budget) { -1 } }
        // 状态是 (pos, used)：不同 used 的路径要各存各的 segment，否则
        // 「2 段前缀 + 逐字」和「0 段前缀 + 整词」会互相覆盖，回溯时取到不属于
        // backPos/backUsed 的那一段（red-tests 审计 1）。
        val chosen = Array(n + 1) { arrayOfNulls<Segment>(budget) }
        best[0][0] = 0.0

        val cache = scratch?.cache ?: HashMap<String, Segment?>(n * 2)
        for (start in 0 until n) {
            for (used in 0 until budget) {
                if (best[start][used] <= NEGATIVE / 2) continue
                liveStates++
                val maxLen = minOf(maxSegmentDigits, n - start)
                for (len in 1..maxLen) {
                    edgeProbes++
                    val sub = digits.substring(start, start + len)
                    val exact = cache.getOrPut(sub) { lookupExact(sub, snapshot, charSource, options, scratch) }
                    val segment = exact
                        ?: if (used < options.maxPrefixSegments && len >= 4) {
                            cache.getOrPut("p:$sub") { lookupPrefix(sub, snapshot, options) }
                        } else {
                            null
                        }
                    if (segment == null) continue
                    val nextUsed = if (segment.source == Source.PREFIX) used + 1 else used
                    val candidate = best[start][used] + segment.score - options.segmentPenalty
                    if (candidate > best[start + len][nextUsed] + 1e-9) {
                        best[start + len][nextUsed] = candidate
                        backPos[start + len][nextUsed] = start
                        backUsed[start + len][nextUsed] = used
                        chosen[start + len][nextUsed] = segment
                    }
                }
            }
        }

        var endUsed = -1
        var endScore = NEGATIVE
        for (used in 0 until budget) {
            if (best[n][used] > endScore) {
                endScore = best[n][used]
                endUsed = used
            }
        }
        if (endUsed < 0) return finish(emptyList())

        val out = ArrayList<Segment>()
        var at = n
        var used = endUsed
        while (at > 0) {
            val previous = backPos[at][used]
            if (previous < 0) break
            out.add(chosen[at][used] ?: break)
            val previousUsed = backUsed[at][used]
            at = previous
            used = previousUsed
        }
        out.reverse()
        if (coveredDigits(out).length != n) return finish(emptyList())
        // 二.8: a cover with more words than the tables can justify is a spelling exercise, not a
        // sentence; the caller's budget (digits / shortest word) rejects it.
        if (out.size > options.maxSegments) return finish(emptyList())

        // Refuse "meaningless single-character soup": a cover made only of chars that spells more
        // than a short phrase is worse than the greedy syllable segmentation already in place.
        if (out.all { it.source == Source.CHARS } && out.sumOf { it.word.length } > options.maxCharOnlyWordLength) {
            return finish(emptyList())
        }
        return finish(out)
    }

    /** Convenience for tests/receipts: the sentence the best cover spells. */
    fun sentence(segments: List<Segment>): String = buildString {
        segments.forEach { append(it.word) }
    }

    /** Digits consumed by [segments]; equals the input run when the cover is complete. */
    fun coveredDigits(segments: List<Segment>): String = buildString {
        segments.forEach { append(it.digits) }
    }

    private fun lookupExact(
        digits: String,
        snapshot: NineKeyLexicon.Snapshot,
        charSource: (String) -> List<String>,
        options: Options,
        reusable: ReusableScratch? = null,
    ): Segment? {
        if (digits.isEmpty()) return null
        for (c in digits) if (c !in '2'..'9') return null
        // 卡顿整改（审计 A）：这里原来每 (start,len) 都 new 四个 ArrayList + LinkedHashSet，
        // 13 位串每键 300+ 次调用会产生上千个临时容器。改成一个 ArrayList 原地去重/裁剪；
        // 异步路径再通过 [ReusableScratch] 跨调用复用这两个容器。
        val words = reusable?.words ?: ArrayList(options.wordsPerSegment * 4)
        words.clear()
        var score = NEGATIVE
        var source = Source.CHARS

        fun add(list: List<String>) {
            for (word in list) {
                if (word.isEmpty()) continue
                if (words.isEmpty()) {
                    words.add(word)
                } else if (!words.contains(word)) {
                    words.add(word)
                }
            }
        }

        val scratch = reusable?.scratch ?: ArrayList<String>(options.wordsPerSegment)
        scratch.clear()
        if (snapshot.full.appendExact(digits, scratch, null, options.wordsPerSegment) > 0) {
            add(scratch)
            score = maxOf(score, options.fullScore * digits.length)
            source = Source.FULL
        }

        scratch.clear()
        if (snapshot.index.appendWords(digits, scratch, options.wordsPerSegment) > 0) {
            // 读音形状：`t9-index` 的键是每个音节首字母的数字码，一个 6 位键可能拖出 6 个字的词
            // （`274552` → 不是很理解啊）。只接受「完整音节码或首字母码恰好等于这段数字」的词，
            // 读音查不到的退化成「字数 ≤ 数字数」（见 [NineKeyReadingShape]）。
            // 只过滤 index 这一张表：full/all 的键本身就是完整音节码，abbrev 是人工简拼表。
            NineKeyReadingShape.keepExact(scratch, digits, snapshot.full)
            if (scratch.isNotEmpty()) {
                add(scratch)
                val candidate = options.indexScore * digits.length
                if (candidate > score) {
                    score = candidate
                    source = Source.INDEX
                }
            }
        }

        scratch.clear()
        if (snapshot.abbrev.appendWords(digits, scratch, options.wordsPerSegment) > 0) {
            add(scratch)
            val candidate = options.abbrevScore * digits.length
            if (candidate > score) {
                // 审计 2：这里原来写成了 `score = options.abbrevScore`（漏乘位数），
                // 长简拼段被压到 0.9 分，输给逐字拼凑。
                score = candidate
                source = Source.ABBREV
            }
        }

        val chars = charSource(digits)
        var added = 0
        for (word in chars) {
            if (word.length != 1) continue
            if (!words.contains(word)) words.add(word)
            if (++added >= options.wordsPerSegment) break
        }
        if (added > 0 && score <= NEGATIVE / 2) {
            score = options.charScore * digits.length
            source = Source.CHARS
        }

        if (words.isEmpty()) return null
        // m05416: t9-index keys are abbreviated/suffix keys, so an entry may carry more characters
        // than the digits it was found under (274552 -> 不是很理解啊). A cover can never spell more
        // characters than it consumes digits; dropping those rows removes the phantom "啊" that
        // rode along inside a longer phrase.
        val length = digits.length
        for (i in words.indices.reversed()) {
            if (words[i].length > length) words.removeAt(i)
        }
        if (words.isEmpty()) return null
        // The returned segment must own its list: with [ReusableScratch] the same ArrayList is
        // cleared on the next lookup, which would otherwise rewrite a segment still on the path.
        val owned = if (reusable == null) words else words.toList()
        return Segment(digits, owned, score, source)
    }

    /** t9-all prefix walk: matches longer words whose digit key starts with [digits]. */
    private fun lookupPrefix(
        digits: String,
        snapshot: NineKeyLexicon.Snapshot,
        options: Options,
    ): Segment? {
        val words = ArrayList<String>(options.wordsPerSegment)
        if (snapshot.all.appendPrefix(digits, words, options.wordsPerSegment) <= 0) return null
        // 前缀查表允许「读音更长」，但不允许「读音形状对不上」：`t9-all` 的键是完整音节码，
        // 一个 13 位输入不该冷不丁冒出一个读成 15 位的词。
        NineKeyReadingShape.keepPrefix(words, digits, snapshot.full)
        if (words.isEmpty()) return null
        return Segment(digits, words, options.prefixScore * digits.length, Source.PREFIX)
    }
}
