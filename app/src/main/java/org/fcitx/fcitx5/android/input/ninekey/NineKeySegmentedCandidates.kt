/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyInitialsFilter
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLiteralLetters

/**
 * 九键「分词候选」：把一条数字串切成若干段，每段给出自己的 top N 候选。
 *
 * 原来的 DP（[NineKeyDpWiring]）只把每段拼成一条整句字符串，段内其它候选被丢掉，用户点一下
 * 就只能上屏整句、或者上屏一个和这一段毫无关系的词。这里把 DP 的 `Segment.words` 原样暴露
 * 出来，并给每个候选记下两件事：
 *
 * - [Chip.consumedDigits]：这一段的数字，点它时就是这段被消耗掉；
 * - [Chip.remainingDigits]：它后面还没被解释的数字，上屏后应立刻用这段剩余串重查候选。
 *
 * 例：`5468426842674`（今天天气）切成 `[5468426 今天/今天…] [842674 天气/…]`，点「今天」只上屏
 * 「今天」，剩下 `842674` 继续留在 preedit 里，候选条随即换成第二段的候选。
 *
 * 纯 Kotlin + 只依赖词表快照，不持有 Android 状态，便于 JVM 单测（见
 * `NineKeySegmentedCandidatesTest`）。任何异常、非数字输入、超过 [MAX_DIGITS] 的串一律返回
 * null，调用方退回原有整句候选。
 */
internal object NineKeySegmentedCandidates {

    /** 一条串最多切几段：超过这个数就不再是「分词」，更像没有意义的逐字拼凑。 */
    const val MAX_SEGMENTS = 6

    /** 每段暴露的候选条数（与 [NineKeyDpSegmenter.Options.wordsPerSegment] 对齐）。 */
    const val WORDS_PER_SEGMENT = 4

    /** 候选条最多塞几个分段候选，避免把整条候选条占满。 */
    const val MAX_CHIPS = 16

    /** 至少两个数字才谈得上分段（一个键只会命中单键字符页）。 */
    const val MIN_DIGITS = 2

    /**
     * 输入串的上限。按键路径本来就有 [NineKeyDpWiring.MAX_DIGITS_SYNC] 的门槛，这里再兜一层，
     * 让「被别的路径塞进来一条超长串」不会把 DP 拖成平方级工作。
     */
    const val MAX_DIGITS = 32

    /** 补首字单字候选的最小串长：两位串的单字段落本来就有单字，不必再补。 */
    private const val MIN_HEAD_CHAR_DIGITS = 4

    /** 首字最多占几个数字（一个音节最多 6 个字母，这里取 5 留余量）。 */
    private const val MAX_HEAD_CHAR_PREFIX = 5

    /** 补叠词候选的最小串长：整串同一个键至少三位（`999` = www）才谈得上重复音节。 */
    private const val MIN_REPEATED_RUN_DIGITS = 3

    /**
     * 一刀切下来的一段。
     *
     * @property digits 这一段覆盖的数字（段与段拼起来等于原串）。
     * @property words 这一段的前 [WORDS_PER_SEGMENT] 个候选，最可信的在前。
     * @property reading 这一段首个候选的读音（`jin tian`），UI 用来画「分词」表头；拿不到时为空串。
     */
    data class Section(
        val digits: String,
        val words: List<String>,
        val score: Double,
        val source: NineKeyDpSegmenter.Source,
        val reading: String = "",
    )

    /**
     * 候选条上的一个分段候选。
     *
     * @property word 上屏的文本。
     * @property sectionIndex 它属于第几段（从 0 开始）。
     * @property consumedDigits 点它时应当从 preedit 里消耗掉的数字（第 0 段到本段为止）。
     * @property remainingDigits 点它之后仍要留在 preedit 里的数字（本段之后的所有段）。
     */
    data class Chip(
        val word: String,
        val sectionIndex: Int,
        val consumedDigits: String,
        val remainingDigits: String,
        /**
         * Which layer produced this chip: `dp` (the segmenter), `rule` (the FUN-1 sentence chain),
         * `engine`/`assoc` (candidate/association side, filled there). DebugBus mirrors it under
         * [NineKeyCandidateRules.CHIP_SOURCE_TAG] so a device trace points at one layer at a time.
         */
        val origin: String = "dp",
    )

    /** 一次分段的结果；[digits] 是它覆盖的完整数字串。 */
    data class Plan(
        val digits: String,
        val sections: List<Section>,
        /**
         * 段候选之外必须保留的「首字」候选（用户反馈 ①）。
         *
         * 整句短语（`347494264` → 第七章）会把同一串数字一次性吃完，于是「第」这种单字在条上
         * 一条都没有：用户先上屏「夜的」，剩下 `diqizhang` 想单独要「第」时无处可点。这里把
         * 首个音节的单字补成一条 chip，[Chip.consumedDigits] 只吃首个音节的数字，剩下的原样留在
         * preedit 里，继续当一次更短的输入。
         *
         * 只对「只有一个段」的切分补：多段时点首字会无声丢掉第一段之后数字，宁可不出。
         */
        val extraChips: List<Chip> = emptyList(),
    ) {
        val isEmpty: Boolean get() = sections.isEmpty()

        /** 每段首个候选拼起来的整句（与 DP 的旧输出一致）。 */
        val sentence: String
            get() = sections.joinToString("") { it.words.firstOrNull().orEmpty() }

        /** 第 [sectionIndex] 段之后剩下的数字；下标越界时为空串。 */
        fun remainingAfter(sectionIndex: Int): String {
            if (sectionIndex !in sections.indices) return ""
            return buildString {
                for (index in sectionIndex + 1 until sections.size) append(sections[index].digits)
            }
        }

        /** 第 0 段到第 [sectionIndex] 段（含）的完整数字；下标越界时为空串。 */
        fun consumedUpTo(sectionIndex: Int): String {
            if (sectionIndex !in sections.indices) return ""
            return buildString {
                for (index in 0..sectionIndex) append(sections[index].digits)
            }
        }

        /** UI 用：每段各自的候选，顺序与段一致（「段1候选 / 段2候选 …」）。 */
        fun sectionWords(): List<List<String>> = sections.map { it.words }

        /** Keep only sections that cover complete syllables from the user's selected split. */
        fun restrictTo(selected: List<String>, readingOf: (String) -> String?): Plan? {
            val offsets = HashMap<Int, Int>(selected.size + 1)
            var offset = 0
            offsets[0] = 0
            for ((index, syllable) in selected.withIndex()) {
                val encoded = NineKeyCandidateRules.encodeDigits(syllable)
                if (encoded.isEmpty() || !digits.startsWith(encoded, offset)) return null
                offset += encoded.length
                offsets[offset] = index + 1
            }
            if (offset != digits.length) return null

            offset = 0
            val matched = sections.map { section ->
                val start = offsets.getValue(offset)
                offset += section.digits.length
                val end = offsets[offset] ?: return null
                val syllables = selected.subList(start, end)
                val words = section.words.filter { word ->
                    NineKeyInitialsFilter.matchesExactSegmentation(readingOf(word), syllables)
                }
                if (words.isEmpty()) return null
                section.copy(words = words, reading = syllables.joinToString(" "))
            }
            val extras = extraChips.filter { chip ->
                val end = offsets[chip.consumedDigits.length] ?: return@filter false
                NineKeyInitialsFilter.matchesExactSegmentation(readingOf(chip.word), selected.take(end))
            }
            return copy(sections = matched, extraChips = extras)
        }

        /**
         * 候选条要显示的扁平列表：按「层」轮转（每段的首候选先排，再排每段的次候选…），
         * 这样条上读起来就是「段1候选 / 段2候选 / 段1次候选 …」，后面的段不会被前一段的
         * 全部候选挤到看不见的地方。
         *
         * 跨段重复的词只保留最早出现的那一条，否则同一个词会在条上出现两次，而点击只能
         * 落到其中一段。
         */
        fun chips(): List<Chip> {
            if (sections.isEmpty()) return emptyList()
            val out = ArrayList<Chip>(minOf(MAX_CHIPS, sections.size * WORDS_PER_SEGMENT))
            val seen = HashSet<String>(sections.size * WORDS_PER_SEGMENT * 2)
            val deepest = sections.maxOf { it.words.size }
            for (level in 0 until deepest) {
                for (index in sections.indices) {
                    val words = sections[index].words
                    if (level >= words.size) continue
                    val word = words[level]
                    if (!seen.add(word)) continue
                    out += Chip(
                        word = word,
                        sectionIndex = index,
                        consumedDigits = consumedUpTo(index),
                        remainingDigits = remainingAfter(index),
                        origin = originOf(sections[index].source),
                    )
                    if (out.size >= MAX_CHIPS) return recordSources(out)
                }
            }
            // 用户反馈 ①：单字名额排在段候选之后，保证「第七章」仍然是这一串的第一条；
            // 「第」作为额外一条出现，点击只吃首个音节。
            for (chip in extraChips) {
                if (!seen.add(chip.word)) continue
                out += chip
                if (out.size >= MAX_CHIPS) break
            }
            return recordSources(out)
        }
    }

    /** Map a DP segment source to the strip-level origin tag (`dp` / `rule`). */
    private fun originOf(source: NineKeyDpSegmenter.Source): String = when (source) {
        NineKeyDpSegmenter.Source.FALLBACK -> "rule"
        else -> "dp"
    }

    /** DebugBus 打点：真机抓 `ninekey.chip.source` 就能知道候选条是哪一层画出来的。 */
    private fun recordSources(chips: List<Chip>): List<Chip> {
        DebugBus.record(
            DebugBus.Level.DEBUG,
            NineKeyCandidateRules.CHIP_SOURCE_TAG,
            "chips=${chips.size} origins=" + chips.joinToString(",") { it.origin },
        )
        return chips
    }

    /**
     * 把 [raw] 切成「段 + 每段候选」。
     *
     * @param raw 纯数字串（`2..9`）；含其它字符时直接返回 null —— 混输的字母串走
     *   [NineKeyDpWiring] 的简拼路径，不在这里解释。
     * @param snapshot 词表快照；还没加载时返回 null。
     * @param charSource 单字兜底（全拼数字串没有词条时逐个查字）。
     * @param readingOf 候选读音，只用于 UI 表头；默认不提供。
     * @param options 覆盖 DP 参数；默认按串长算段数上限、每段 [WORDS_PER_SEGMENT] 条，
     *   并按整串长度自适应收窄单段宽度（G100，见 [NineKeyAdaptiveWidth]）。
     */
    fun plan(
        raw: String,
        snapshot: NineKeyLexicon.Snapshot?,
        charSource: (String) -> List<String> = { emptyList() },
        readingOf: (String) -> String? = { null },
        options: NineKeyDpSegmenter.Options? = null,
    ): Plan? {
        val digits = raw.trim()
        if (digits.length < MIN_DIGITS || digits.length > MAX_DIGITS) return null
        if (!digits.all { it in '2'..'9' }) return null
        val table = snapshot ?: return null
        val baseOptions = options ?: NineKeyDpSegmenter.Options(
            wordsPerSegment = WORDS_PER_SEGMENT,
            maxSegments = (digits.length / MIN_DIGITS).coerceAtLeast(1),
            // G100：长串单段最多 9 位（≤8 位仍 16 位），DP 枚举的状态转移随之下降。
            adaptiveWidth = true,
        )
        // 段数上限必须传给 DP：事后再丢弃会让长串（例如 16 位 8 个两字词）一条分段候选都没有。
        // 交给 DP 的话，它在 6 段内找不到完整覆盖就会返回空，正好退回整句候选。
        val effective = if (baseOptions.maxSegments > MAX_SEGMENTS) {
            baseOptions.copy(maxSegments = MAX_SEGMENTS)
        } else {
            baseOptions
        }
        // 词表解析是最脏的一环（表被换掉、字符表被清空都可能在按键中途发生）；任何异常都退回
        // 原有整句候选，绝不让一次按键把输入法打崩。
        val segments = runCatching {
            NineKeyDpSegmenter.segment(digits, table, charSource, effective)
        }.getOrDefault(emptyList())
        if (segments.isEmpty()) return null
        if (segments.size > MAX_SEGMENTS) return null

        val sections = ArrayList<Section>(segments.size)
        for (segment in segments) {
            val words = segment.words.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(WORDS_PER_SEGMENT)
                .toList()
            // 段内一个候选都没有就说明这次切分不可用（例如只剩空白的 FALLBACK），整条退回。
            if (words.isEmpty()) return null
            val reading = runCatching { readingOf(words.first()) }.getOrNull().orEmpty()
            sections += Section(segment.digits, words, segment.score, segment.source, reading)
        }
        if (sections.isEmpty()) return null
        val extras = ArrayList<Chip>(2)
        headCharChip(digits, sections.first(), charSource)?.let(extras::add)
        extras += repeatedWordChips(digits, table)
        return Plan(digits, sections, extras)
    }

    /**
     * 整串都按在同一个键上时的叠词候选（`999` → 呜呜呜）。
     *
     * 词库里 999 这一桶只有「下周一/云游戏/县医院/又又又」这类缩略词，而「呜呜呜」在全拼表里
     * 是 `989898`（wu'wu'wu）——它和 999 的逐字读音毫无关系，DP 与 byte guard 都不会给它名额。
     * 所以这里按「同一音节重复」的规则单独补一条 chip：整串都消耗掉，点一下直接上屏叠词。
     */
    private fun repeatedWordChips(
        digits: String,
        snapshot: NineKeyLexicon.Snapshot,
    ): List<Chip> {
        if (digits.length < MIN_REPEATED_RUN_DIGITS) return emptyList()
        val words = runCatching {
            NineKeyLiteralLetters.reduplicatedWords(digits, snapshot.full)
        }.getOrDefault(emptyList())
        return words.map { word ->
            Chip(word = word, sectionIndex = 0, consumedDigits = digits, remainingDigits = "", origin = "rule")
        }
    }

    /**
     * 首个音节里「与短语不同的那个单字」——用户反馈 ① 的兜底。
     *
     * 例子：`347494264` 在 t9-full 里整串就是短语（第七章），DP 因此只有一段；用户先上屏「夜的」，
     * 剩下 `7494264` 的候选里有「第七章」却没有「第」。这里按首个音节逐位找哪个前缀的单字表里
     * 含「第」（`34` → 第），补一条只消耗 `34` 的 chip。
     *
     * 只有整串就是一段、且首个候选是≥2 字的词时才补：单字段落本来就有单字候选，多段切分时
     * 点首字会让第二段的数字被无声丢弃。
     */
    private fun headCharChip(
        digits: String,
        section: Section,
        charSource: (String) -> List<String>,
    ): Chip? {
        if (digits.length < MIN_HEAD_CHAR_DIGITS) return null
        // 多段切分时第 0 段只覆盖前几个数字，点它的单字会丢后面几段，宁可不出。
        if (section.digits != digits) return null
        val word = section.words.firstOrNull() ?: return null
        if (word.length < 2) return null
        val head = word.substring(0, 1)
        if (section.words.any { it == head }) return null
        val limit = minOf(MAX_HEAD_CHAR_PREFIX, section.digits.length - 1)
        for (length in 1..limit) {
            val prefix = section.digits.substring(0, length)
            val chars = runCatching { charSource(prefix) }.getOrDefault(emptyList())
            if (head in chars) {
                return Chip(
                    word = head,
                    sectionIndex = 0,
                    consumedDigits = prefix,
                    remainingDigits = section.digits.substring(length),
                    origin = originOf(section.source),
                )
            }
        }
        return null
    }

    /**
     * 把候选条上被点的那一条解析回它的分段信息。
     *
     * [buffer] 必须仍然以 [Chip.remainingDigits] 结尾，且长度对得上，否则说明这条 chip 属于已经
     * 过期的一轮（用户又按了键 / 上屏了别的词），应当拒绝而不是错误地消耗数字。
     */
    fun resolve(chips: List<Chip>, label: String, buffer: String): Chip? {
        if (chips.isEmpty() || label.isEmpty() || buffer.isEmpty()) return null
        return chips.firstOrNull { chip ->
            chip.word == label &&
                buffer.length == chip.consumedDigits.length + chip.remainingDigits.length &&
                buffer.endsWith(chip.remainingDigits)
        }
    }
}
