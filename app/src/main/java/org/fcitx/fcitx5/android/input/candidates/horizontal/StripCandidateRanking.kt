/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.PinyinSpill
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import android.content.Context
import org.fcitx.fcitx5.android.data.lm.CharBigramScorer
import org.fcitx.fcitx5.android.data.lm.LmCache
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.data.pinyin.SyllableCharIndex
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.fcitx.fcitx5.android.input.candidates.CandidateLayers
import org.fcitx.fcitx5.android.input.candidates.CompositeCandidateScore
import org.fcitx.fcitx5.android.input.candidates.CommonPhrases
import org.fcitx.fcitx5.android.input.candidates.HotwordCandidates
import org.fcitx.fcitx5.android.data.pinyin.NineKeyPinyinModel
import org.fcitx.fcitx5.android.input.candidates.CandidateRemainderFilter
import org.fcitx.fcitx5.android.input.candidates.CandidateTextFilter
import org.fcitx.fcitx5.android.input.candidates.FuzzyRecall
import org.fcitx.fcitx5.android.input.candidates.KaomojiSuggestions
import org.fcitx.fcitx5.android.input.candidates.LatinCandidates
import org.fcitx.fcitx5.android.core.candidates.CandidateRanker
import org.fcitx.fcitx5.android.core.candidates.CandidateRankerRegistry
import org.fcitx.fcitx5.android.input.candidates.RemainderCandidateFilter
import org.fcitx.fcitx5.android.input.candidates.CandidateSnapshot
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.Layer
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.fcitx.fcitx5.android.input.candidates.Ranked

internal class StripCandidateRanking(val host: Host, val queries: StripCandidateQueries) {
    interface Host {
        val context: Context
        val englishMode: Boolean
        val panelPreedit: String
        val preeditHadCommittedPart: Boolean
        var lastCode: String
        val lastCommittedCode: String
        val lastCommittedSegment: String
        val latinRawPreedit: String
        val recentEmoji: List<String>
        val arithmeticCommittedIndex: Int
        val contextualUnitIndex: Int
        val auxIndexBase: Int
        val emojiAuxIndex: Int
        val emojiRecommendIndex: Int
        val appliedHostComposition: String?
        fun latinPanelVisible(): Boolean
        fun t9EnglishActive(): Boolean
        fun passwordFieldNow(): Boolean
    }

    var latinDictionaryBacked: Set<String> = emptySet()

    /** 三.1 类型化候选 chip：aux 负索引 → 类型；本帧被用户删除的 aux 文案。 */
    val auxChipTypes = HashMap<Int, CandidateChipType>()
    /** G6：aux 负索引 → 纠错置信度；只用于给 UI 显示强弱，不参与是否替换的判定。 */
    val auxChipConfidences = HashMap<Int, Double>()

    /**
     * 三.1: resolve the chip type of a rendered index. Auxiliary chips carry their type in
     * [auxChipTypes]; local/engine chips are typed from their text.
     */
    fun chipTypeOf(index: Int, text: String): CandidateChipType {
        if (index == host.emojiAuxIndex) return CandidateChipType.EMOJI
        if (index == host.emojiRecommendIndex) return CandidateChipType.EMOJI
        if (index == host.arithmeticCommittedIndex || index == host.contextualUnitIndex) return CandidateChipType.FORMAT
        if (index == CandidateEmoji.ENTRY_INDEX) return CandidateChipType.EMOJI
        return auxChipTypes[index] ?: CandidateChipType.NORMAL
    }

    /**
     * G6：该下标 chip 的纠错置信度；非纠错 chip 或未记录时按 1.0（无可降级信息）。
     * 仅用于 UI 展示强弱，是否替换仍由 [CorrectionConfidence.shouldReplace] 判定。
     */
    fun chipConfidenceOf(index: Int): Double = auxChipConfidences[index] ?: 1.0

    /**
     * m02745: ordering bucket of one rendered chip, carried into [CandidateSnapshot].
     *
     * The layer only describes the chip; it never changes the array the strip renders. Injected
     * phrases are the one exception the strip cannot infer from the index alone.
     */
    fun snapshotLayerOf(text: String, index: Int): Layer = when {
        index == KaomojiSuggestions.INDEX -> Layer.EMOJI
        LatinCandidates.isLatinIndex(index) -> Layer.LATIN
        index <= PHRASE_INDEX_BASE -> Layer.SENTENCE
        chipTypeOf(index, text) == CandidateChipType.EMOJI -> Layer.EMOJI
        index <= host.auxIndexBase -> when (chipTypeOf(index, text)) {
            CandidateChipType.ABBREV -> Layer.ABBREV
            CandidateChipType.SPELL -> Layer.CORRECTION
            CandidateChipType.CORRECTION -> Layer.CORRECTION
            CandidateChipType.EMOJI -> Layer.EMOJI
            else -> Layer.REMAINDER
        }
        index < 0 -> Layer.REMAINDER
        isLatinText(text) -> Layer.LATIN
        else -> Layer.PREFIX
    }

    fun recoverReading(entries: StripEntries, key: String, frame: Frame) {
        val exact = PinyinAbbrevIndex.exactPhrase(key)
        val pos = org.fcitx.fcitx5.android.data.ranking.JiebaPos.current
        val choices = (listOfNotNull(exact) + frame.lookups.words(key))
            .distinct().filterNot { HiddenCandidates.isHidden(it) }
            .sortedByDescending { if (it == exact) Int.MAX_VALUE else pos.frequency(it) }.take(3)
        var ticket = host.auxIndexBase
        for (phrase in choices.asReversed()) {
            val at = entries.words.indexOf(phrase)
            if (at > 0) entries.promote(at, 0)
            if (at < 0) {
                while (ticket in auxChipTypes || ticket in entries.ids) ticket--
                auxChipTypes[ticket] = CandidateChipType.ABBREV
                entries.insert(0, phrase, ticket--)
            }
        }
    }

    /**
     * m02501 A: the code used for the phrase table. [lastCode] is written after layering (it is a
     * ranking key), so the phrase lookup must read the live 26-key preedit instead; nine-key
     * sessions are excluded because their digit run is not a pinyin code.
     */
    fun phraseCode(): String {
        if (host.englishMode) return ""
        if (NineKeyLocalCandidates.preedit() != null || NineKeyLocalCandidates.hasLocalChips()) return ""
        return host.panelPreedit.lowercase()
    }

    /** m02287: an engine chip made only of ASCII letters/digits/punctuation is a latin echo. */
    private fun isLatinText(text: String): Boolean =
        text.isNotEmpty() && text.all { it.code < 0x80 } && text.any { it.isLetter() }

    /**
     * m02287: layer of one rendered chip. Engine output is classified by shape/position:
     * the first Chinese candidate = SENTENCE, its siblings = PREFIX, and after a partial commit
     * all engine candidates describe the remainder (REMAINDER). Auxiliary chips keep their typed
     * layer, latin echoes move behind every Chinese layer, emoji stay last.
     */
    private fun layerOf(
        text: String,
        index: Int,
        firstChineseEngine: Boolean,
    ): Layer {
        if (index == host.emojiAuxIndex || index == host.emojiRecommendIndex || index == CandidateEmoji.ENTRY_INDEX) return Layer.EMOJI
        if (LatinCandidates.isLatinIndex(index)) return Layer.LATIN
        if (host.t9EnglishActive()) return Layer.LATIN
        return when (chipTypeOf(index, text)) {
            CandidateChipType.ABBREV -> Layer.ABBREV
            CandidateChipType.SPELL -> Layer.CORRECTION
            CandidateChipType.CORRECTION -> Layer.CORRECTION
            CandidateChipType.FORMAT -> Layer.CORRECTION
            CandidateChipType.EMOJI -> Layer.EMOJI
            CandidateChipType.EMAIL -> Layer.CORRECTION
            else -> when {
                index < 0 -> Layer.REMAINDER
                isLatinText(text) -> Layer.LATIN
                host.preeditHadCommittedPart -> Layer.REMAINDER
                firstChineseEngine -> Layer.SENTENCE
                else -> Layer.PREFIX
            }
        }
    }

    // Render-local only. The native and augmented passes share expensive
    // spelling lookups, but never share commit indices, editor text or a cache
    // with another frame. A changed lexicon takes effect on the next render.
    inner class Frame {
        private val code = host.panelPreedit
        val full = NineKeyLexicon.current()?.full
        val lookups by lazy(LazyThreadSafetyMode.NONE) {
            StripFrameLookups(
                { key -> full?.spelledWords(key, 32).orEmpty() },
                { key -> PinnedCandidates.words(host.context, key) },
            )
        }
        val exactCache = HashMap<String, Boolean>(16)
        val learned by lazy(LazyThreadSafetyMode.NONE) { queries.sentences.learnedWordsForPreedit(code) }
        var primaryPath: List<String>? = null
            private set
        val sentences by lazy(LazyThreadSafetyMode.NONE) {
            runCatching {
                val combined = LinkedHashSet<String>()
                val words = queries.sentences.sentenceExtraWords(code, combined) { primaryPath = it }
                val decoded = queries.sentences.decodedSentenceWords(code)
                words to if (combined.isEmpty()) decoded else combined.toList() + decoded
            }.getOrDefault(emptyList<String>() to emptyList())
        }
    }

    /**
     * m02287: single ordering entry for the strip and (through the published snapshot) the
     * expanded window. ranking-memory's [CandidateRanker], when installed, scores the two
     * Chinese engine layers; without it the engine order is preserved.
     */
    fun layerCandidates(
        rawTexts: Array<String>,
        rawIndices: IntArray,
        frame: Frame,
    ): Pair<Array<String>, IntArray> {
        latinDictionaryBacked = emptySet()
        // m02387 B: drop candidates that spell the already-committed head again (候选输出 for the
        // remaining code shuchu). Runs before every sort so strip and dropdown share one source.
        var texts = rawTexts
        var indices = rawIndices
        // m03074 4: numbers and latin echoes never belong on the Chinese strip. A latin run the
        // user is still typing is served by [LatinCandidates] below as an explicit tail chip, so
        // the engine's raw latin echo is dropped here instead of being shown twice.
        if (!host.englishMode && !host.t9EnglishActive()) {
            val keptTexts = ArrayList<String>(texts.size)
            val keptIndices = ArrayList<Int>(texts.size)
            for (i in texts.indices) {
                val text = texts[i]
                if (CandidateTextFilter.isPureNumber(text)) continue
                if (isLatinText(text) || PinyinSpill.matches(text, host.panelPreedit)) continue
                keptTexts.add(text)
                keptIndices.add(indices[i])
            }
            texts = keptTexts.toTypedArray()
            indices = keptIndices.toIntArray()
        }
        if (texts.size > 1 && host.lastCommittedSegment.isNotEmpty() && host.lastCode.isNotEmpty()) {
            val keptTexts = ArrayList<String>(texts.size)
            val keptIndices = ArrayList<Int>(texts.size)
            for (i in texts.indices) {
                if (!CandidateRemainderFilter.shouldDrop(
                        texts[i], host.lastCommittedSegment, host.lastCommittedCode, host.lastCode
                    )
                ) {
                    keptTexts.add(texts[i])
                    keptIndices.add(indices[i])
                }
            }
            if (keptTexts.size != texts.size) {
                texts = keptTexts.toTypedArray()
                indices = keptIndices.toIntArray()
            }
        }
        // m03100: the committed head also leaves a stale whole-run preedit behind, so the engine
        // keeps returning words that spell the committed part again. Compare each candidate's own
        // readings with the remaining letters instead of the old substring heuristic.
        if (!host.englishMode && texts.isNotEmpty()) {
            val remainder = RemainderCandidateFilter.remainderOf(host.panelPreedit)
            if (remainder.isNotEmpty() && remainder.length < host.panelPreedit.length) {
                val filtered = RemainderCandidateFilter.apply(texts.toList(), remainder)
                if (filtered.size != texts.size) {
                    val byText = HashMap<String, Int>(indices.size)
                    for (i in texts.indices) byText[texts[i]] = indices[i]
                    texts = filtered.toTypedArray()
                    indices = IntArray(filtered.size) { byText[filtered[it]] ?: it }
                }
            }
        }
        // A single syllable (`he`) should not be drowned by multi-syllable prefix expansions
        // (盒马/和鸣). Instead of dropping them we penalise them in the ranker below, so they stay
        // reachable but never push the exact words (和/河/喝) off the strip.
        // suggestions only: each chip carries a dedicated aux index so a tap commits through
        // commitAuxiliary and never rewrites the composition behind the user's back.
        // m02501 A: spoken phrases for a fully typed pinyin code (xingba -> 行吧). They are
        // suggestions only: each chip carries a dedicated aux index so a tap commits through
        // commitAuxiliary and never rewrites the composition behind the user's back.
        if (!host.englishMode && !host.preeditHadCommittedPart && NineKeyLocalCandidates.preedit() == null &&
            !NineKeyLocalCandidates.hasLocalChips() && queries.sentenceDecodeEnabled()
        ) {
            // 26 键整句：多音节全拼经词级 bigram 解码成一句整句（`ni'hao` -> 你好）。只有
            // 全拼且词表已加载时才出，负索引走 aux 提交，绝不改写引擎 composing。
            // P0-2：整串精确词（九键表/热词）排在逐字解码之前——长句里用户常用的 2–4 字词
            // 只有这几个词源能给出来，解码槽位只认识引擎候选里的单字。
            val (exact, generated) = frame.sentences
            val alternatives = queries.sentences.nativeSentenceAlternatives.words.filterNot(HiddenCandidates::isHidden)
            if (exact.isNotEmpty() || alternatives.isNotEmpty() || generated.isNotEmpty()) {
                val known = texts.toHashSet()
                val extraTexts = ArrayList<String>(MAX_SENTENCE_CHIPS)
                val extraIndices = ArrayList<Int>(MAX_SENTENCE_CHIPS)
                fun append(words: List<String>, indexBase: Int) {
                    for (word in words) {
                        if (extraTexts.size >= MAX_SENTENCE_CHIPS) break
                        if (word.isNotBlank() && known.add(word)) {
                            extraTexts.add(word)
                            extraIndices.add(indexBase - extraTexts.lastIndex)
                        }
                    }
                }
                append(exact, SENTENCE_INDEX_BASE)
                append(alternatives, NATIVE_ALTERNATIVE_INDEX_BASE)
                append(generated, GENERATED_SENTENCE_INDEX_BASE)
                if (extraTexts.isNotEmpty()) {
                    texts = texts + extraTexts.toTypedArray()
                    indices = indices + extraIndices.toIntArray()
                }
            }
        }
        if (!CommonPhrases.isLoaded()) {
            queries.ensureCommonPhrasesLoaded()
        } else if (!host.preeditHadCommittedPart) {
            val code = phraseCode()
            val existing = texts.toHashSet()
            val extra = ArrayList<String>(3)
            val extraIndices = ArrayList<Int>(3)
            CommonPhrases.lookup(code).forEachIndexed { slot, word ->
                if (word.isBlank() || !existing.add(word)) return@forEachIndexed
                extra.add(word)
                extraIndices.add(PHRASE_INDEX_BASE - slot)
            }
            if (extra.isNotEmpty()) {
                texts = texts + extra.toTypedArray()
                indices = indices + extraIndices.toIntArray()
            }
            // Hotword pack (brands / places / apps): same aux contract as phrases, slightly
            // lower priority so a curated spoken phrase always wins the chip.
            if (HotwordCandidates.isLoaded()) {
                val used = texts.toHashSet()
                val words = ArrayList<String>(3)
                val wordIndices = ArrayList<Int>(3)
                HotwordCandidates.lookup(code, 3).forEachIndexed { slot, word ->
                    if (word.isBlank() || !used.add(word)) return@forEachIndexed
                    words.add(word)
                    wordIndices.add(HOTWORD_INDEX_BASE - slot)
                }
                if (words.isNotEmpty()) {
                    texts = texts + words.toTypedArray()
                    indices = indices + wordIndices.toIntArray()
                }
            }
        }
        // m0xxxx 中英混输: the latin run in the preedit becomes 1..3 english chips at the tail.
        // They are pure commit-as-is aux chips (Layer.LATIN), so Chinese stays first and the
        // engine composition is never rewritten.
        if (!host.englishMode && !host.t9EnglishActive() && !host.preeditHadCommittedPart && NineKeyLocalCandidates.preedit() == null &&
            !NineKeyLocalCandidates.hasLocalChips() && LatinCandidates.safeComposition(host.latinRawPreedit, host.panelPreedit, host.appliedHostComposition, host.latinPanelVisible())
        ) {
            val latinCandidates = LatinCandidates.candidates(
                preedit = host.panelPreedit,
                syllables = NineKeyPinyinModel.syllables(),
                exactHit = { word ->
                    // O(1) dictionary probe: `suggest(word, 256)` walked the whole 19k table
                    // once per suffix candidate, which showed up as per-key latency.
                    T9EnglishSuggestions.lookup(word)
                },
            )
            val latinWords = latinCandidates.map { it.text }
            latinDictionaryBacked = latinCandidates.filter { it.dictionaryBacked }.mapTo(HashSet()) { it.text }
            if (latinWords.isNotEmpty()) {
                queries.ensureT9EnglishLoaded()
                val existing = texts.toHashSet()
                val extra = ArrayList<String>(latinWords.size)
                val extraIndices = ArrayList<Int>(latinWords.size)
                latinWords.forEachIndexed { slot, word ->
                    if (word.isBlank() || !existing.add(word)) return@forEachIndexed
                    extra.add(word)
                    extraIndices.add(LatinCandidates.latinIndex(slot))
                }
                if (extra.isNotEmpty()) {
                    texts = texts + extra.toTypedArray()
                    indices = indices + extraIndices.toIntArray()
                }
            }
        }
        // Keep every learned word selectable, but only repeated direct selections
        // can displace a complete native phrase. Aliases and auto-commits are weaker.
        var learnedHead: List<Pair<String, Int>> = emptyList()
        if (!host.englishMode && host.panelPreedit.isNotEmpty()) {
            val learnedWords = frame.learned
            if (learnedWords.isNotEmpty()) {
                val headTexts = ArrayList<String>(learnedWords.size)
                val headIndices = ArrayList<Int>(learnedWords.size)
                for (word in learnedWords) {
                    headTexts.add(word)
                    headIndices.add(CandidateTicket.learnedSelectionIndex(word, rawTexts, rawIndices,
                        LEARNED_INDEX_BASE - headTexts.size + 1))
                }
                val learned = headTexts.zip(headIndices)
                val code = RemainderCandidateFilter.normalize(host.panelPreedit)
                val longPhrase = code.length >= 6 && code.all { it in 'a'..'z' } &&
                    !host.preeditHadCommittedPart && headTexts.first().length >= 3
                if (longPhrase) {
                    val winner = UserCandidateRanker.get(host.context).confirmedSpelling(code, headTexts)
                    learnedHead = learned.filter { it.first == winner }
                    // Preserve native order and tickets for words already in the engine.
                    val missing = learned.filter { it.first !in texts }
                    if (missing.isNotEmpty()) {
                        texts = texts + missing.map { it.first }.toTypedArray()
                        indices = indices + missing.map { it.second }.toIntArray()
                    }
                } else {
                    val learnedSet = learnedWords.toHashSet()
                    val restTexts = ArrayList<String>(texts.size)
                    val restIndices = ArrayList<Int>(indices.size)
                    for (i in texts.indices) {
                        if (texts[i] in learnedSet) continue
                        restTexts.add(texts[i])
                        restIndices.add(indices[i])
                    }
                    texts = (headTexts + restTexts).toTypedArray()
                    indices = (headIndices + restIndices).toIntArray()
                    learnedHead = learned
                }
            }
        }
        if (texts.isEmpty()) return texts to indices
        val exactQuery = if (!host.englishMode) RemainderCandidateFilter.normalize(host.panelPreedit) else ""
        val lettersOnlyPreedit = exactQuery.isNotEmpty() &&
            host.panelPreedit.all { it in 'a'..'z' || it == '\'' } &&
            NineKeyLocalCandidates.preedit() == null
        // Snapshot once for this frame. Never block a cold first keystroke on
        // the worker that owns the reading table's initialization lock.
        val ready = if (lettersOnlyPreedit && exactQuery.length in 1..6)
            SingleSyllableChars.exactCharactersIfReady(exactQuery) else emptyList()
        val readingRow = ready.orEmpty()
        val singleSyllableInput = readingRow.isNotEmpty()
        val exactSyllableHead = LinkedHashMap<String, Int>()
        val exactChars = readingRow.toHashSet()
        if (!host.englishMode && lettersOnlyPreedit && exactQuery.length in 1..6) {
            // A one-letter reading such as n can be both a complete syllable and a prefix.
            // Keep its exact matches first and fill a sparse strip with ranked prefix matches.
            val syllableChars = when {
                exactQuery.length == 1 && readingRow.size < 4 ->
                    (readingRow + queries.sentences.syllableWords(exactQuery, prefix = true)).distinct().take(6)
                singleSyllableInput || ready == null ->
                    (readingRow.take(12) + queries.sentences.syllableWords(exactQuery, prefix = false)).distinct()
                else -> emptyList()
            }
            val charSet = syllableChars.toHashSet()
            val keptTexts = ArrayList<String>(texts.size)
            val keptIndices = ArrayList<Int>(indices.size)
            for (i in texts.indices) {
                val text = texts[i]
                if (exactQuery.length == 1 && text.length > 2 && text[1] == ' ' &&
                    text[0] in '㐀'..'鿿' && text.substring(2).all(Char::isLetter)) continue
                if (singleSyllableInput && text.length == 1 && text[0] in '\u4e00'..'\u9fff') {
                    val reading = SingleSyllableChars.readingOf(text)
                    val matches = text in exactChars || reading == exactQuery
                    if (!matches && reading != null) continue
                    if (matches && indices[i] >= 0 && exactSyllableHead.size < 6) {
                        exactSyllableHead.putIfAbsent(text, indices[i])
                    }
                } else if (text in charSet) {
                    continue
                }
                keptTexts.add(text)
                keptIndices.add(indices[i])
            }
            val extraIndices = ArrayList<Int>(syllableChars.size)
            val extra = ArrayList<String>(syllableChars.size)
            for (char in syllableChars) {
                if (char.isBlank() || char in keptTexts) continue
                val auxiliaryIndex = SYLLABLE_INDEX_BASE - extra.size
                extraIndices.add(auxiliaryIndex)
                extra.add(char)
                if (singleSyllableInput && exactSyllableHead.size < 6) {
                    exactSyllableHead[char] = auxiliaryIndex
                }
            }
            if (extra.isNotEmpty()) {
                texts = (extra + keptTexts).toTypedArray()
                indices = (extraIndices + keptIndices).toIntArray()
            } else {
                texts = keptTexts.toTypedArray()
                indices = keptIndices.toIntArray()
            }
        }
        // 学习式模糊音召回：只有用户已经学出来的模糊对（zh/z、ch/c…）才补几个变体词，
        // 追加在精确候选之后，不挤掉正确读音。
        if (!host.englishMode && lettersOnlyPreedit && exactQuery.length in 2..6 && exactQuery.all { it in 'a'..'z' }) {
            val fuzzy = runCatching { FuzzyRecall.words(host.context, exactQuery, 3) }.getOrDefault(emptyList())
            if (fuzzy.isNotEmpty()) {
                val existing = texts.toHashSet()
                val add = fuzzy.filterNot { it in existing }
                if (add.isNotEmpty()) {
                    val addIndices = IntArray(add.size) { FUZZY_INDEX_BASE - it }
                    texts = (texts.asList() + add).toTypedArray()
                    indices = (indices.asList() + addIndices.toList()).toIntArray()
                }
            }
        }
        fun exactReadingOf(text: String): Boolean {
            // The complete one-letter row already includes polyphones. A lone onset
            // cannot spell a longer word. Do not open the handwriting table here.
            if (exactQuery.length == 1) return text in exactChars
            return frame.exactCache.getOrPut(text) {
                text in exactChars || RemainderCandidateFilter.pinyinOf(text) == exactQuery
            }
        }

        // The native engine weighs word context. Once it has an exact longer sentence,
        // assembled alternatives should follow native full and partial candidates.
        var nativeLength = 0
        if (lettersOnlyPreedit && indices.any { it in generatedIndices }) {
            for (position in texts.indices) {
                val word = texts[position]
                if (indices[position] < 0 || word.length < 3 ||
                    (nativeLength != 0 && word.length < 5) ||
                    !word.all { it in '㐀'..'鿿' } || !exactReadingOf(word)
                ) continue
                nativeLength = word.length
                if (nativeLength >= 5) break
            }
        }
        fun deferGenerated(index: Int, word: String) = index in generatedIndices &&
            ReadingPresentation.deferAssembly(nativeLength, word.length)
        val entries = ArrayList<Ranked>(texts.size)
        var firstChineseEngine = true
        for (i in texts.indices) {
            val index = indices[i]
            val text = texts[i]
            val latin = LatinCandidates.isLatinIndex(index)
            val hotword = !latin && index <= HOTWORD_INDEX_BASE
            val phrase = !latin && !hotword && index <= PHRASE_INDEX_BASE
            val first = index >= 0 && firstChineseEngine && !isLatinText(text) &&
                chipTypeOf(index, text) == CandidateChipType.NORMAL
            if (first) firstChineseEngine = false
            entries.add(
                Ranked(
                    text = text,
                    layer = when {
                        latin -> Layer.LATIN
                        deferGenerated(index, text) -> Layer.SENTENCE_FALLBACK
                        phrase -> Layer.SENTENCE
                        else -> layerOf(text, index, first)
                    },
                    score = when {
                        phrase -> 1.0
                        hotword -> 0.95
                        else -> 0.0
                    },
                    source = when {
                        latin -> "latin"
                        phrase -> "phrase"
                        hotword -> "hotword"
                        index < 0 -> "aux"
                        else -> "engine"
                    },
                )
            )
        }
        // m02501 B: the emoji entry/suggestions must always end the strip (before the pager
        // affordance), even when the ranker or the layer order would float a chip forward.
        // m05416: word-bigram coherence breaks the ties the linear ranker leaves behind. Only
        // the packaged table's presence enables it, so unit tests and a missing asset keep the
        // previous ordering bit-for-bit.
        // `he` 只该先出「和/河/喝」；引擎把「合肥/河北」这类前缀词也当候选，这里给它们加罚分，
        // 让它们的顺序落在精确词之后（不删除，仍可下拉找到）。
        val previousWord = if (host.passwordFieldNow()) "" else host.lastCommittedSegment
        val composedRanker = CandidateRanker { preedit, text ->
            val exactReading = if (lettersOnlyPreedit) exactReadingOf(text) else null
            CompositeCandidateScore.compose(
                base = CandidateRankerRegistry.ranker?.score(preedit, text) ?: 0.0,
                preeditLength = preedit.length,
                textLength = text.length,
                // Incomplete readings and initials keep their own order and avoid the LM lookup.
                coherence = if (
                    exactReading == true && !singleSyllableInput &&
                    preedit.length >= CompositeCandidateScore.COHERENCE_MIN_PREEDIT &&
                    text.length >= CompositeCandidateScore.COHERENCE_MIN_TEXT
                ) {
                    CharBigramScorer.coherence(text)
                } else {
                    0.0
                },
                adaptiveBonus = if (previousWord.isNullOrBlank()) {
                    0.0
                } else {
                    val context = if (exactReading == true && !singleSyllableInput)
                        CharBigramScorer.contextBonus(previousWord, text) else 0.0
                    LmCache.cache.bonus(previousWord, text) + context
                },
                exactReading = exactReading,
                singleSyllableInput = singleSyllableInput,
            )
        }
        val ranked = CandidateLayers.rank(entries, host.lastCode, composedRanker)
            .let { list ->
                list.filter { it.layer != Layer.EMOJI } + list.filter { it.layer == Layer.EMOJI }
            }
        if (ranked.isEmpty()) return texts to indices
        val byText = HashMap<String, Int>(texts.size * 2)
        for (i in texts.indices) byText.putIfAbsent(texts[i], indices[i])
        val preferredNativePrefix = queries.sentences.nativeSentenceAlternatives.preferredPrefix(
            ranked.asSequence().map { it.text }.filter { byText.getValue(it) >= 0 },
        )

        // Full readings get the first slots in a whole-run composition. Keep the existing
        // frequency/context order among them and leave fuzzy, shorthand and prefix hits reachable.
        val fullReadingHead = if (lettersOnlyPreedit && !singleSyllableInput &&
            !host.preeditHadCommittedPart && exactQuery.length >= 4
        ) {
            ranked.asSequence().filter { entry ->
                val index = byText.getValue(entry.text)
                val wholeRunSource = index >= 0 ||
                    index in (SENTENCE_INDEX_BASE - MAX_SENTENCE_CHIPS + 1)..SENTENCE_INDEX_BASE ||
                    index in (HOTWORD_INDEX_BASE - 2)..HOTWORD_INDEX_BASE ||
                    index in nativeAlternativeIndices || (index in generatedIndices && !deferGenerated(index, entry.text))
                wholeRunSource &&
                    (preferredNativePrefix == null || entry.text !in queries.sentences.nativeSentenceAlternatives.unsupported) &&
                    entry.text.length >= 2 &&
                    entry.text.all { it in '㐀'..'鿿' } &&
                    (index in nativeAlternativeIndices || exactReadingOf(entry.text))
            }.take(4).map { it.text to byText.getValue(it.text) }.toList()
        } else emptyList()
        val prefixHead = preferredNativePrefix?.let { listOf(it to byText.getValue(it)) }.orEmpty()
        val singles = if (singleSyllableInput && exactQuery.length >= 2) {
            val tags = org.fcitx.fcitx5.android.data.ranking.JiebaPos.current
            val head = SyllableCharIndex.commonHead(exactQuery, readingRow, tags::has)
            SyllableCharIndex.frequentBackups(head, tags::characterFrequency, exactQuery).mapNotNull { word ->
                byText[word]?.let { word to it }
            }
        } else exactSyllableHead.toList()
        val priority = learnedHead + singles + fullReadingHead + prefixHead
        if (priority.isEmpty() && ranked.size == texts.size &&
            ranked.indices.all { ranked[it].text == texts[it] }
        ) return texts to indices
        val outTexts = ArrayList<String>(ranked.size)
        val outIndices = ArrayList<Int>(ranked.size)
        for (entry in ranked) {
            val index = byText[entry.text] ?: continue
            outTexts.add(entry.text)
            outIndices.add(index)
        }
        if (outTexts.isEmpty()) return texts to indices
        // Keep learned choices ahead of frequency-ranked exact readings and prefixes.
        if (priority.isNotEmpty()) {
            val seen = HashSet<String>(outTexts.size + priority.size)
            val promotedTexts = ArrayList<String>(outTexts.size + priority.size)
            val promotedIndices = ArrayList<Int>(outTexts.size + priority.size)
            for ((word, index) in priority) {
                if (seen.add(word)) {
                    promotedTexts.add(word)
                    promotedIndices.add(index)
                }
            }
            for (i in outTexts.indices) {
                if (seen.add(outTexts[i])) {
                    promotedTexts.add(outTexts[i])
                    promotedIndices.add(outIndices[i])
                }
            }
            return promotedTexts.toTypedArray() to promotedIndices.toIntArray()
        }
        return outTexts.toTypedArray() to outIndices.toIntArray()
    }
}
