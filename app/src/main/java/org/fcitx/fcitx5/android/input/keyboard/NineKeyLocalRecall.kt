// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import org.fcitx.fcitx5.android.input.candidates.NineKeyNeighborTolerance
import android.content.Context
import org.fcitx.fcitx5.android.data.ranking.ContextScorer
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.input.candidates.NineKeyLearnedWords
import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.data.lexicon.ninekey.G63DictProbe
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateBudget
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.candidates.NineKeyCharacters
import org.fcitx.fcitx5.android.input.candidates.NineKeyFuzzy
import org.fcitx.fcitx5.android.input.candidates.NineKeyLearnedBoost
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyPerf
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits
import org.fcitx.fcitx5.android.input.candidates.NineKeyScoring
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeySingleDigit
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.fcitx.fcitx5.android.input.candidates.NineKeyUsage
import org.fcitx.fcitx5.android.input.ninekey.NineKeyQualityGate
import org.fcitx.fcitx5.android.input.ninekey.NineKeyReadingShape
import timber.log.Timber

/** One query reads a stable copy of the user's filters. No view or commit access. */
internal class NineKeyLocalRecall(
    private val context: Context,
    private val fullPinyinOf: (String) -> String?,
    private val initialsOfWord: (String) -> String?,
    private val activeContextScorer: () -> ContextScorer?,
    private val warmPrefix: (NineKeyAll, String) -> Unit,
) {
    private companion object {
        /** Last buffer logged by the candidate diagnostics (per process, not per keyboard). */
        private var lastLoggedBuffer: String? = null
        /** T4: a candidate whose character count differs from the input syllables loses this much. */
        private const val LENGTH_PENALTY = 0.8
        /** T4: single characters for a complete syllable start above the word candidates. */
        private const val CHARACTER_BASE = 1.0
        private const val CHARACTER_RANK_STEP = 0.02
    }

    /**
     * Candidates for the current digit run, fused from the exact table hits, the shorthand
     * (initials) lookup and the fuzzy initial variants of each DP segmentation.
     *
     * The tables are prewarmed on attach ([NineKeyLexicon]), so this never parses on the UI
     * thread; while the one-shot background load is still running the strip stays empty for that
     * key and the next key picks the tables up.
     */
    fun localCandidates(
        selectedLetter: Char?,
        mixedFallback: Boolean,
        lastCommittedWord: String?,
        buffer: String,
        ordered: List<NineKeySegmenter.Segmentation>,
        probe: NineKeyLocalProbe?,
    ): List<String> {
        val lexicon = NineKeyLexicon.current() ?: run {
            // P0: the load is usually in flight; the ready listener republishes the strip when it
            // completes, so returning empty here costs at most the first keys of the session.
            Timber.d("ninekey lexicon not ready, digits=%d", buffer.length)
            probe?.mark("prewarmStart")
            NineKeyLexicon.prewarm(context)
            probe?.mark("prewarmNoLexicon")
            return emptyList()
        }
        if (buffer.length == 1) {
            val result = singleDigitCandidates(buffer[0], selectedLetter)
            probe?.mark("singleDigit")
            return result
        }

        if (lexicon.index.size == 0) {
            // The phrase table (custom phrases + emoji) is published before the word index is
            // ready. Offering it now means the strip shows only emoji and no Chinese candidate.
            Timber.d("ninekey index not ready, digits=%d", buffer.length)
            probe?.mark("prewarmStart")
            NineKeyLexicon.prewarm(context)
            probe?.mark("prewarmNoIndex")
            return emptyList()
        }
        if (buffer != lastLoggedBuffer) {
            lastLoggedBuffer = buffer
            Timber.i(
                "ninekey candidates digits=%d index=%d full=%d phrases=%d english=%d",
                buffer.length, lexicon.index.size, lexicon.full.size,
                lexicon.phrases.size, lexicon.english.size
            )
        }

        // #1/#2: a run the syllable inventory cannot split (97, 5259, 53543, kekge) still has
        // shorthand words in the dedicated abbreviation/index tables. Mixed fallback segmentations
        // cannot round-trip through encodeDigits, so they take the same path.
        if (ordered.isEmpty() || mixedFallback) {
            probe?.mark("fallbackStart")
            val fallback = NineKeyPerf.timedMicros("local.fallback") {
                NineKeyCandidateRules.shorthandFallback(
                    digits = buffer,
                phrases = lexicon.phrases,
                index = lexicon.index,
                english = lexicon.english,
                abbrev = lexicon.abbrev,
                    full = lexicon.full,
                )
            }
            probe?.mark("fallback")
            if (fallback.isNotEmpty()) {
                // 读音形状校验后如果一条都不剩，还是返回未过滤的结果：这个分支专门兜底
                // 「音节表切不开」的串，宁可多给几条也不要把候选条清空。
                val shaped = ArrayList(fallback)
                keepExactShapes(shaped, buffer, lexicon.full)
                probe?.mark("fallbackShape")
                return if (shaped.isEmpty()) fallback else shaped
            }
            // U2：这一串连兜底表都查不到，说明多半是按错了一位相邻键。只在这种「零候选」
            // 时刻才尝试单键替换，避免污染正常输入；命中即返回，不参与排序。
            val neighborHit = NineKeyPerf.timedMicros("local.neighbor") {
                neighborFallback(buffer, lexicon)
            }
            probe?.mark("neighbor")
            if (neighborHit != null) return neighborHit
        }

        val scored = LinkedHashMap<String, Double>()
        val sources = HashMap<String, NineKeyRanking.Source>()
        val extraDigits = HashMap<String, Int>()
        val selectedWords = HashSet<String>()
        val ranker = runCatching { UserCandidateRanker.get(context) }.getOrNull()
            ?.takeIf { it.isReadyForNineKey() }
        // Each selection updates both stores. Use session history only until the persistent ranker is ready.
        val userRanking = if (ranker == null) NineKeyUsage.ranking(buffer) else emptyList()

        fun userFrequency(word: String): Double {
            if (userRanking.isEmpty()) return 0.0
            val index = userRanking.indexOf(word)
            if (index < 0) return 0.0
            return (userRanking.size - index).toDouble() / userRanking.size
        }

        fun sourcePriority(source: NineKeyRanking.Source): Int = when (source) {
            NineKeyRanking.Source.EXACT -> 4
            NineKeyRanking.Source.PREFIX -> 3
            NineKeyRanking.Source.ABBREV -> 2
            NineKeyRanking.Source.FUZZY -> 1
        }

        fun offer(
            word: String,
            score: Double,
            source: NineKeyRanking.Source,
            selected: Boolean = false,
        ) {
            if (word.isEmpty()) return
            val previous = scored[word]
            val previousSource = sources[word]
            val replace = previous == null || previousSource == null ||
                sourcePriority(source) > sourcePriority(previousSource) ||
                (sourcePriority(source) == sourcePriority(previousSource) && score > previous)
            if (replace) {
                scored[word] = score
                sources[word] = source
                if (selected) selectedWords += word else selectedWords -= word
            } else if (selected) {
                selectedWords += word
            }
        }

        fun offerAll(
            words: List<String>,
            segmentScore: Double,
            source: NineKeyRanking.Source,
            selected: Boolean = false,
        ) {
            words.forEachIndexed { rank, word ->
                offer(
                    word,
                    NineKeyScoring.candidateScore(
                        segmentScore = segmentScore,
                        rankWeight = NineKeyScoring.rankWeight(rank),
                        // 清单 1：上下文 bigram 只在排序层做乘法 rerank（NineKeyRanking），
                        // 基础分里不再叠加，避免同一信号被放大两次。
                        bigramProbability = 0.0,
                        userFrequency = userFrequency(word),
                    ),
                    source,
                    selected,
                )
            }
        }

        // Exact shorthand/English entries for the whole run stay competitive, as before.
        // Phrases (custom shorthand + emoji) are deliberately ranked below the Chinese exact and
        // prefix candidates: at 0.0 they used to occupy the first slots and push 汉字 out.
        probe?.mark("setup")
        val phrases = ArrayList<String>(2)
        lexicon.phrases.appendWords(buffer, phrases, 2)
        if (phrases.isNotEmpty()) {
            Timber.i("ninekey phrases hits=%d digits=%d (table=%d)", phrases.size, buffer.length, lexicon.phrases.size)
        }
        offerAll(phrases, 0.35, NineKeyRanking.Source.EXACT)
        offerAll(org.fcitx.fcitx5.android.input.candidates.NineKeyClause.lookup(buffer),
            0.35, NineKeyRanking.Source.EXACT)
        val english = ArrayList<String>(4)
        lexicon.english.appendWords(buffer, english, 4)
        // 英文词按数字码命中的可能性很低（43556→hello），但它们是合法候选；给一个中等基础分，
        // 否则 0.0 会让它们永远排在末尾、被 30 条上限截掉。
        offerAll(english, 0.25, NineKeyRanking.Source.EXACT)

        // 简拼: the shipped index is keyed by the initials of multi-syllable words
        // (64 = 你好), so the raw digit run is already a shorthand code.
        val abbreviation = ArrayList<String>(32)
        // B：两位以内的串必须查 index 桶（含简拼）—— `nb`→牛逼、`ma`→码 都在这一桶里，
        // 只走字母/首字母路径会漏掉整词。
        abbreviation.addAll(
            NineKeyCandidateRules.wholeInitials(lexicon.index, buffer, lexicon.full)
        )
        keepExactShapes(abbreviation, buffer, lexicon.full)
        offerAll(abbreviation, 0.0, NineKeyRanking.Source.ABBREV)

        // T3: longer words also contribute their own prefix as a shorthand candidate
        // (97767 = 战双帕弥什 → 97 = 战双), so abbreviation users see the word they typed.
        val prefixWords = ArrayList<String>(32)
        lexicon.index.appendPrefixWords(buffer, prefixWords, 32)
        keepPrefixShapes(prefixWords, buffer, lexicon.full)
        offerAll(prefixWords, -0.5, NineKeyRanking.Source.PREFIX)
        val abbrevWords = ArrayList<String>(4)
        lexicon.abbrev.appendWords(buffer, abbrevWords, 4)
        keepExactShapes(abbrevWords, buffer, lexicon.full)
        offerAll(abbrevWords, -0.3, NineKeyRanking.Source.ABBREV)
        // Prefix lookup can overwrite a direct index hit before the reading check.
        val directShortCodes = if (buffer.length in 2..NineKeyQualityGate.INITIALS_BUCKET_MAX_DIGITS) {
            (abbreviation + abbrevWords).filterTo(HashSet()) {
                NineKeyQualityGate.directInitials(it, initialsOfWord(it), buffer)
            }
        } else {
            // Only accept long codes verified by the curated phrase itself, never guessed splits.
            lexicon.full.dailyShortWords(buffer).filterTo(HashSet()) { it in abbreviation }
        }

        // B: full-pinyin table fallback for incomplete runs (kebukey 5328539 → 可不可以).
        // Exact matches are preferred; the prefix walk only runs for runs of four or more digits.
        probe?.mark("indexShape")
        val fullWords = ArrayList<String>(32)
        val fullPinyins = ArrayList<String>(32)
        lexicon.full.appendExact(buffer, fullWords, fullPinyins, 32)
        lexicon.full.appendPrefix(buffer, fullWords, fullPinyins, 32)
        offerAll(fullWords, -0.2, NineKeyRanking.Source.PREFIX)

        // 两段组合：`buxianglijie` 这类「两个完整词」的整串在词表里没有独立条目，
        // 但 2894264(不想) + 54543(理解) 都在 full 表里。按每个切点查左右精确词并拼成
        // 2 词候选，再交给下面的统一评分，避免整句 DP 只出单段时把组合词漏掉。
        if (buffer.length >= 4) {
            val leftWords = ArrayList<String>(4)
            val leftPinyin = ArrayList<String>(4)
            val rightWords = ArrayList<String>(4)
            val rightPinyin = ArrayList<String>(4)
            for (cut in 2 until buffer.length) {
                leftWords.clear(); leftPinyin.clear()
                rightWords.clear(); rightPinyin.clear()
                lexicon.full.appendExact(buffer.substring(0, cut), leftWords, leftPinyin, 3)
                if (leftWords.isEmpty()) continue
                lexicon.full.appendExact(buffer.substring(cut), rightWords, rightPinyin, 3)
                if (rightWords.isEmpty()) continue
                for (left in leftWords.take(2)) {
                    for (right in rightWords.take(2)) {
                        if (left.length + right.length > 8) continue
                        val pair = left + right
                        if (pair.length <= buffer.length) continue
                        offer(pair, 0.55, NineKeyRanking.Source.PREFIX)
                    }
                }
            }
        }

        // 方案二：投影表每键最多 8–10 条，常用词会被同键长词挤掉（温州/临平/德思勤…）。
        // t9-all.txt 是从 modern-cn 全量词表生成的兜底表（32.5 万键、每键 ≤6 词、词长 ≤4），
        // 精确与短前缀都能命中，命中后仍走同一套评分，不会压过精选表的精确词。
        probe?.mark("fullSplit")
        val allWords = ArrayList<String>(32)
        val dictProbe = probe?.let { G63DictProbe.begin(it.id) }
        try {
            val bucket = buffer.take(2)
            val resident = lexicon.all.residentPrefix(bucket)
            if (resident != null) resident.appendPrefix(buffer, allWords, 32)
            else warmPrefix(lexicon.all, bucket)
        } finally {
            if (dictProbe != null) {
                probe?.mark("allLookup")
                G63DictProbe.finish(dictProbe)
                probe?.mark("dictLog")
            }
        }
        keepPrefixShapes(allWords, buffer, lexicon.full)
        offerAll(allWords, -0.6, NineKeyRanking.Source.PREFIX)

        // #3: a two-digit syllable (`38` = du/fu) also has a single-character page, so 毒 can be
        // picked even though it never appears in the word tables.
        if (buffer.length == 2) {
            // 2-digit runs that are a real single syllable (43 = he) should surface 和/河/喝/合
            // as characters; shorthand runs (62 = nb) keep the old low weight so 牛逼 still wins.
            val charBase = if (SingleSyllableChars.hasDigits(buffer)) 1.1 else 0.2
            val seenChars = HashSet<String>()
            SingleSyllableChars.charsForDigits(buffer, 10).forEachIndexed { rank, ch ->
                seenChars.add(ch)
                offer(ch, charBase - rank * 0.02, NineKeyRanking.Source.EXACT)
            }
            NineKeyCharacters.current()?.entries(buffer)?.take(12)?.forEachIndexed { rank, ch ->
                if (!seenChars.contains(ch.toString())) {
                    offer(ch.toString(), charBase - 0.3 - rank * 0.02, NineKeyRanking.Source.EXACT)
                }
            }
        }

        // G75 P0：简拼桶（首字母码查 index）只对 ≤6 位输入启用。再长的输入查出来的只是「数字键
        // 恰好撞上首字母码」的长词条，拼进展开窗就是 遮山镇快乐 这类不是人话的整句。
        // 音节数/首字母串后面还要给字节守卫的 ABBREV 白名单做二次校验，这里先取到。
        val typedSegmentation = ordered.firstOrNull()
        val inputSyllables = typedSegmentation?.syllables?.size ?: 0
        val typedInitials = typedSegmentation?.initials.orEmpty()
        if (NineKeyQualityGate.initialsBucketEnabled(buffer.length)) {
            for ((segIndex, segmentation) in ordered.take(4).withIndex()) {
                val code = NineKeyCandidateRules.encodeDigits(segmentation.initials)
                // T5: the segmentation the user picked in the left column wins over generic
                // abbreviation words; the +1 now lives inside NineKeyRanking (selectedSegment),
                // where it cannot outrank an exact full-code match.
                val selected = segIndex == 0
                if (code.length >= NineKeyCandidateRules.MIN_DIGITS) {
                    val words = ArrayList<String>(8)
                    lexicon.index.appendWords(code, words, 8)
                    keepExactShapes(words, code, lexicon.full)
                    offerAll(words, segmentation.score, NineKeyRanking.Source.ABBREV, selected)
                }
                // 自适应模糊：精确**词**已经够多（≥ ENOUGH_EXACT_HITS）就不再扩模糊，避免主线程上
                // 白跑 4 段分割 × 变体次数的索引查询，也避免读音不对的词挤进候选。
                // 注意计数口径是 EXACT 多字词，不是 scored.size：后者早已被 32 条 PREFIX 灌满，
                // 用它当闸门等于把模糊音永久关掉（review 抓到的回归）。
                val policy = CorrectionPolicy.read(context,true)
                if (NineKeyFuzzy.gate(policy.mask != 0, sources)) {
                    val fuzzyCodes = LinkedHashSet<String>()
                    for (initials in NineKeyFuzzy.initialsVariants(segmentation.initials)) {
                        if (policy.blockedPair(segmentation.initials,initials)) continue
                        val fuzzyCode = NineKeyCandidateRules.encodeDigits(initials)
                        if (fuzzyCode.length >= NineKeyCandidateRules.MIN_DIGITS && fuzzyCode != code) {
                            fuzzyCodes += fuzzyCode
                        }
                    }
                    for (fuzzyCode in fuzzyCodes) {
                        val words = ArrayList<String>(4)
                        lexicon.index.appendWords(fuzzyCode, words, 4)
                        keepExactShapes(words, fuzzyCode, lexicon.full)
                        offerAll(words, segmentation.score, NineKeyRanking.Source.FUZZY, selected)
                    }
                }
            }
        }

        // Bytes-level guard: only keep words whose *own* pinyin encodes to the typed run or an
        // extension of it. Prefix walks and the initials index can otherwise surface words that
        // merely share a digit substring (bu meng matched 不能自己, and a fuzzy variant produced
        // the nonsense 不能己己 while the exact 不能 was pushed out).
        if (scored.isNotEmpty()) {
            val kept = LinkedHashMap<String, Double>(scored.size)
            val keptSources = HashMap<String, NineKeyRanking.Source>(scored.size)
            val keptExtra = HashMap<String, Int>(scored.size)
            scored.forEach { (word, score) ->
                val hint = sources[word] ?: NineKeyRanking.Source.PREFIX
                // 卡顿整改：这里的读音查询每个候选一次，同一帧后面还要再查（readingAware/
                // longestCandidateCode），统一走 LRU 后每个词只真正查一次表。
                val pinyin = fullPinyinOf(word)
                val code = pinyin?.let {
                    NineKeyCandidateRules.encodeDigits(it.replace("'", ""))
                }
                // C: source is exclusive. A fuzzy hit stays fuzzy (it is only blocked from the
                // top three, not dropped by the byte guard); exact/prefix come from the word's
                // own pinyin code, and an abbreviation-table hit still counts as abbrev.
                val source = when {
                    hint == NineKeyRanking.Source.FUZZY -> NineKeyRanking.Source.FUZZY
                    code == null -> hint
                    code == buffer -> NineKeyRanking.Source.EXACT
                    code.startsWith(buffer) -> NineKeyRanking.Source.PREFIX
                    word in directShortCodes -> NineKeyRanking.Source.ABBREV
                    // G75 P0：ABBREV 白名单不再无条件放行。候选字数不能超过输入音节数，且
                    // 它的首字母串必须和用户敲的逐字母相等，否则只是数字键撞上了首字母码
                    // （`遮山镇快乐` 5 字 4 音节、首字母 zszkl ≠ zskl）。
                    hint == NineKeyRanking.Source.ABBREV -> if (
                        NineKeyQualityGate.acceptsAbbrevWord(
                            word = word,
                            inputSyllables = inputSyllables,
                            typedInitials = typedInitials,
                            wordInitials = initialsOfWord(word),
                            digits = buffer,
                        )
                    ) {
                        NineKeyRanking.Source.ABBREV
                    } else {
                        null
                    }
                    else -> null
                } ?: return@forEach
                kept[word] = score
                keptSources[word] = source
                keptExtra[word] = if (code != null && code.startsWith(buffer)) {
                    (code.length - buffer.length).coerceAtLeast(0)
                } else {
                    0
                }
            }
            scored.clear()
            scored.putAll(kept)
            sources.clear()
            sources.putAll(keptSources)
            extraDigits.clear()
            extraDigits.putAll(keptExtra)
        }

        // T4: penalise candidates whose character count differs from the syllable count the DP
        // selected, then put single characters first when the run is one full syllable (96 → 我),
        // because "wo" is a complete syllable and users expect the character before the words.
        // （inputSyllables 已在 G75 简拼桶前算好，整段候选共用同一份。）
        if (scored.isNotEmpty()) {
            val penalized = LinkedHashMap<String, Double>(scored.size)
            scored.forEach { (word, score) ->
                penalized[word] = if (word in directShortCodes) score
                    else score - kotlin.math.abs(word.length - inputSyllables) * LENGTH_PENALTY
            }
            scored.clear()
            scored.putAll(penalized)
        }
        if (inputSyllables == 1) {
            val syllable = ordered.first().syllables.firstOrNull()
            if (syllable != null) {
                val code = NineKeyCandidateRules.encodeDigits(syllable)
                val chars = NineKeyCharacters.current()?.entries(code).orEmpty()
                chars.take(12).forEachIndexed { rank, char ->
                    val score = CHARACTER_BASE - rank * CHARACTER_RANK_STEP
                    offer(char.toString(), score, NineKeyRanking.Source.EXACT)
                }
            }
        }

        // C: rank through NineKeyRanking (exact > prefix > abbrev > fuzzy, selected +1 capped),
        // then enforce the existing deterministic budget and the 24–30 tier composition.
        // 清单 1「个人学习闭环」：九键此前只把学习加成叠在已有候选上，学过的词本身从不进候选池，
        // 于是打 chenlong 选过「陈隆」、再打 cl 时它永远不出现（词库根本没有这个词）。这里把同码
        // 的学习词补进候选池，来源记 EXACT、分数取本轮最高分，后续 NineKeyLearnedBoost 再抬。
        probe?.mark("shapeFuzzy")
        if (ranker != null) {
            val learnedWords = runCatching { ranker.wordsForCode(buffer) }.getOrDefault(emptyList())
            val injected = NineKeyLearnedWords.missing(buffer, scored.keys, learnedWords)
            if (injected.isNotEmpty()) {
                val base = scored.values.maxOrNull() ?: 1.0
                injected.forEach { word ->
                    scored[word] = base
                    sources[word] = NineKeyRanking.Source.EXACT
                }
            }
        }
        probe?.mark(if (ranker == null) "learnerOff" else "learnerWords")
        val scoredItems = scored.map { (word, score) ->
            NineKeyScoring.Scored(
                word = word,
                rawScore = score,
                source = sources[word] ?: NineKeyRanking.Source.EXACT,
                extraDigits = extraDigits[word] ?: 0,
                selectedSegment = word in selectedWords,
            )
        }
        val ranked = NineKeyPerf.timedMicros("local.rank") { NineKeyScoring.rankCandidates(scoredItems) }
        probe?.mark("rank")
        // 缺陷「读写双轨」：提交路径写的是 UserCandidateRanker（usage.tsv），排序却只读进程内的
        // NineKeyUsageHistory，重启即丢，用过的词照样排不出来。这里把 26 键同一个学习加成
        // 以加性方式接到九键分数上——来源优先级（EXACT > PREFIX > ABBREV > FUZZY）与长度惩罚
        // 都不变，学习只影响档位内部的先后。读不到学习文件时原样返回。
        val learned = if (ranker == null) {
            ranked
        } else {
            // E3：正反馈（boost，0..2）与连续跳过惩罚（skipPenalty，-0.5..0）走同一条加性通道。
            // 两者相加天然落在 [-0.5, MAX_BOOST]：boost 自身已 clamp 到非负。
            NineKeyLearnedBoost.apply(ranked, buffer) { word, code ->
                ranker.boost(word, code) + ranker.skipPenalty(code, word)
            }
        }
        // 清单 1：前一词 → 候选的轻度 bigram rerank；无模型/无前文时原样返回。
        // 上屏联想由 HorizontalCandidateComponent 在宿主确认写入后统一发布，避免插入正在输入的候选。
        probe?.mark("boost")
        val predictions = emptyList<String>()
        val reranked = NineKeyRanking.rerankWithContext(lastCommittedWord, learned, predictions)
        // 清单 1/6：跨来源同词合并分数后去重；精确词仍由 NineKeyRanking 的 EXACT 语义挡在最前。
        // 白名单是「预算前 30 ∪ 全部 EXACT」：只取前 30 时，一个 PREFIX+ABBREV+FUZZY 三处
        // 都沾边的词（权重和 2.4 > EXACT 的 2.0）能把纯 EXACT 词挤出白名单，而这里是成员
        // 过滤，被挤出的候选是整条消失而不是掉位。
        val allowed = NineKeyCandidateBudget.allowedWords(reranked)
        val capped = reranked.filter { it.word in allowed || it.word in directShortCodes }
        // 清单 6：分层配额按输入串长自适应（1/2/3 位 24 条，≥4 位词 24 + 前缀 6）。
        val composed = NineKeyPerf.timedMicros("local.compose") { NineKeyResultLimits.composeAdaptiveByLength(capped, buffer.length) }
        // 二.1：上下文重排必须是最后一步——预算合并会把 EXACT 分统一压到上限（2.5），合并后的
        // 顺序由 firstSeen 决定；只有在这一步重排才对用户真正看到的候选条生效。打分器未就绪、
        // 设置项关闭或前文缺失时原样返回，与没有本功能时完全一致。
        val result = NineKeyRanking.contextualOrder(composed, activeContextScorer(), lastCommittedWord)
        probe?.mark("finishRanking")
        return result
    }

    /**
     * U2：整串一个候选都没有时的最后一级兜底——把某一位换成相邻键再查一遍。
     *
     * 只在 [localCandidates] 的「音节表切不开且兜底表也查不到」分支调用，因此不会与正常
     * 候选竞争；命中即整条返回，不参与排序，也不会压过任何精确命中。
     */
    private fun neighborFallback(
        buffer: String,
        lexicon: NineKeyLexicon.Snapshot,
    ): List<String>? {
        // 6 是 U2 内核的默认上限：再多就会把「按错一位」变成「猜词」，且每个变体都要查表。
        val variants = NineKeyNeighborTolerance.variants(buffer, maxVariants = 6, maxLength = 12)
        for (variant in variants) {
            val hit = NineKeyCandidateRules.shorthandFallback(
                digits = variant,
                phrases = lexicon.phrases,
                index = lexicon.index,
                english = lexicon.english,
                abbrev = lexicon.abbrev,
                full = lexicon.full,
            )
            if (hit.isEmpty()) continue
            val shaped = ArrayList(hit)
            keepExactShapes(shaped, variant, lexicon.full)
            return if (shaped.isEmpty()) hit else shaped
        }
        return null
    }

    private fun singleDigitCandidates(digit: Char, selectedLetter: Char?): List<String> {
        val syllables = NineKeySyllables.current() ?: return emptyList()
        val chars = NineKeyCharacters.current() ?: return emptyList()
        val initial = NineKeySingleDigit.candidates(digit, selectedLetter, syllables, chars)
        val direct = selectedLetter?.let { SingleSyllableChars.exactCharactersIfReady(it.toString()) }
        val letters = selectedLetter?.toString() ?: NineKeySingleDigit.lettersFor(digit)
        val frequent = SingleSyllableChars.frequentLetters(letters)
        val literal = if (direct.isNullOrEmpty()) initial.take(2) else direct.take(2)
        val base = (literal + frequent + initial).distinct()
        val lexicon = NineKeyLexicon.current() ?: return base
        // B：一位键只补至多 [NineKeyCandidateRules.SINGLE_DIGIT_WORD_LIMIT] 条同键常用词 ——
        // 单字页才是这一档的主内容；整屏同键长词会把「先挑字」的路径挤没。展开窗仍可通过深前缀
        // 扫描拿到更多（见 scheduleDeepScan），所以这里不必再塞 32 条。
        val extras = NineKeyCandidateRules.singleDigitWords(
            lexicon.index,
            digit.toString(),
        )
        if (extras.isEmpty()) return base
        // 同键词也要过读音形状校验：一位键的前缀桶里可能混进读音对不上的长词。
        val shaped = ArrayList<String>(extras.size)
        shaped.addAll(extras)
        keepPrefixShapes(shaped, digit.toString(), lexicon.full)
        return (base + if (shaped.isEmpty()) extras else shaped).distinct()
    }

    /**
     * p0-service 的「读音形状校验」接到九键取词路径上。
     *
     * [NineKeyCandidateRules.candidatesFor] / [NineKeyCandidateRules.sentenceCandidates] 只有在
     * 调用方传入 [NineKeyFull] 时才校验读音；九键的候选是从各张表直接拼出来的，不经过那两个
     * 函数，所以这里在表查询之后显式走一遍同样的规则：
     *
     * - 精确查表（`index.appendWords`、分词码、模糊码）用 [NineKeyReadingShape.keepExact]：
     *   读音码或首字母码必须**等于**这一格的数字串；
     * - 前缀查表（`index.appendPrefixWords`、`all.appendPrefix`）用
     *   [NineKeyReadingShape.keepPrefix]：允许读音更长，但补全必须停止在音节边界。
     *
     * 读音查不到的词（英文、emoji、生僻词）按老规矩放行，不会因为词表缺读音就整条消失；
     * 查询本身包在 runCatching 里，形状校验失败只丢这一层的候选，不影响整次发布。
     *
     * @param full 当前词表快照的 [NineKeyLexicon.Snapshot.full]；调用方取一次快照传进来。
     */
    private fun keepExactShapes(words: MutableList<String>, digits: String, full: NineKeyFull?) {
        if (words.isEmpty() || full == null || digits.isEmpty()) return
        runCatching { NineKeyReadingShape.keepExact(words, digits, full) }
    }

    private fun keepPrefixShapes(words: MutableList<String>, digits: String, full: NineKeyFull?) {
        if (words.isEmpty() || full == null || digits.isEmpty()) return
        runCatching { NineKeyReadingShape.keepPrefix(words, digits, full) }
    }
}
