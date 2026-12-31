/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.PinyinSpill
import org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions
import org.fcitx.fcitx5.android.data.theme.*
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import android.content.Context
import org.fcitx.fcitx5.android.data.lm.CharBigramScorer
import org.fcitx.fcitx5.android.data.lm.LmCache
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.input.candidates.ArithmeticSuggestions
import org.fcitx.fcitx5.android.input.candidates.SyllableCharIndex
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.candidates.UnitConversionSuggestions
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.fcitx.fcitx5.android.data.contacts.ContactCandidateIndex
import org.fcitx.fcitx5.android.input.candidates.CandidateLayers
import org.fcitx.fcitx5.android.input.candidates.CompositeCandidateScore
import org.fcitx.fcitx5.android.input.candidates.CommonPhrases
import org.fcitx.fcitx5.android.input.candidates.ExactPhrasePromotion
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
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.mechdancer.dependency.manager.must

internal class StripCandidateRanking(private val host: Host, private val queries: StripCandidateQueries) {
    interface Host {
        val context: Context
        val englishMode: Boolean
        val panelPreedit: String
        val preeditHadCommittedPart: Boolean
        val lastCode: String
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
     * [auxChipTypes]; local/engine chips are typed from their text, with contact names upgraded
     * from the injected [ContactCandidateIndex].
     */
    fun chipTypeOf(index: Int, text: String): CandidateChipType {
        if (index == host.emojiAuxIndex) return CandidateChipType.EMOJI
        if (index == host.emojiRecommendIndex) return CandidateChipType.EMOJI
        if (index == host.arithmeticCommittedIndex || index == host.contextualUnitIndex) return CandidateChipType.FORMAT
        if (index == CandidateEmoji.ENTRY_INDEX) return CandidateChipType.EMOJI
        val stored = auxChipTypes[index] ?: CandidateChipType.NORMAL
        if (stored == CandidateChipType.NORMAL && ContactCandidateIndex.contains(text)) {
            return CandidateChipType.CONTACT
        }
        return stored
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
            CandidateChipType.NUMBER -> Layer.CORRECTION
            CandidateChipType.EMOJI -> Layer.EMOJI
            CandidateChipType.CONTACT -> Layer.REMAINDER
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
        val learned by lazy(LazyThreadSafetyMode.NONE) { queries.learnedWordsForPreedit(code) }
        var primaryPath: List<String>? = null
            private set
        val sentences by lazy(LazyThreadSafetyMode.NONE) {
            runCatching {
                val combined = LinkedHashSet<String>()
                val words = queries.sentenceExtraWords(code, combined) { primaryPath = it }
                val decoded = queries.decodedSentenceWords(code)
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
            val alternatives = queries.nativeSentenceAlternatives.words.filterNot(HiddenCandidates::isHidden)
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
                    (readingRow + queries.syllableWords(exactQuery, prefix = true)).distinct().take(6)
                singleSyllableInput || ready == null ->
                    (readingRow.take(12) + queries.syllableWords(exactQuery, prefix = false)).distinct()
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
        val preferredNativePrefix = queries.nativeSentenceAlternatives.preferredPrefix(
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
                    (preferredNativePrefix == null || entry.text !in queries.nativeSentenceAlternatives.unsupported) &&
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

    /**
     * 去重 + 追加键盘侧候选（简拼/纠错/英文/emoji）。追加项使用独立负索引区间，
     * 排序始终在精确/简拼之后；emoji 只追加 1 个，且不抢首候选的位置。
     */
    fun enhanceWithAux(
        texts: Array<String>,
        nativeIndices: IntArray,
        frame: Frame,
        allowEmoji: Boolean,
        preedit: String,
        nineKeyDigits: String?,
    ): Pair<Array<String>, IntArray> {
        val (dedupedTexts, dedupedIndices) = CandidateDedupe.dedupe(texts, nativeIndices)
        val seen = HashSet<String>(dedupedTexts.size + 8)
        seen.addAll(dedupedTexts)
        val outTexts = ArrayList<String>(dedupedTexts.size + 8)
        val outIndices = ArrayList<Int>(dedupedTexts.size + 8)
        outTexts.addAll(dedupedTexts)
        outIndices.addAll(dedupedIndices.toList())
        var aux = 0
        auxChipTypes.clear()
        auxChipConfidences.clear()
        val daily = if (!host.englishMode && !SingleSyllableChars.preferLiteralReading(preedit) && nineKeyDigits == null && !host.preeditHadCommittedPart &&
            preedit.length in 3..40 && preedit.all { it in 'a'..'z' }) {
            if (!PinyinAbbrevIndex.isLoaded()) queries.ensureAbbrevLoaded()
            PinyinAbbrevIndex.dailyMatches(preedit, queries.spellSuggestionsEnabled())
        } else emptyList()
        fun append(text: String, type: CandidateChipType, confidence: Double = 1.0) {
            if (text.isBlank() || !seen.add(text)) return
            outTexts.add(text)
            val index = host.auxIndexBase - aux
            outIndices.add(index)
            auxChipTypes[index] = type
            auxChipConfidences[index] = confidence
            aux++
        }
        if (host.t9EnglishActive()) {

            queries.englishWords.forEach { append(it, CandidateChipType.ENGLISH) }
        } else {
            // 一.1：简拼候选紧随引擎候选，位于纠错/补全之前。
            // 三.1（m01600 A2）：九键条也追加同一套类型化 chip，不再按九键本地会话抑制。
            val abbrevHitsNow = queries.abbrevCandidates(preedit, dedupedTexts.size, false)
            if (preedit.length >= 5 && abbrevHitsNow.isNotEmpty()) {
                // 整词简拼（kfzjsw → 孔夫子旧书网）：引擎往往会给出更长的错误切分并占满首屏。
                // If the engine already produced the same word, promote that plain entry instead of
                // injecting a decorated duplicate — 「简孔夫子旧书网」 followed by another
                // 「孔夫子旧书网」读起来像两个候选，用户要的是首候选就是普通词。
                abbrevHitsNow.forEachIndexed { i, word ->
                    val existing = outTexts.indexOf(word)
                    if (existing >= 0) {
                        if (existing != i) {
                            outTexts.removeAt(existing)
                            val movedIndex = outIndices.removeAt(existing)
                            outTexts.add(i, word)
                            outIndices.add(i, movedIndex)
                        }
                    } else {
                        outTexts.add(i, word)
                        val index = host.auxIndexBase - aux
                        outIndices.add(i, index)
                        auxChipTypes[index] = CandidateChipType.ABBREV
                        aux++
                    }
                }
                seen.addAll(abbrevHitsNow)
            } else {
                abbrevHitsNow.forEach { append(it, CandidateChipType.ABBREV) }
            }
            for (match in daily) {
                if (match.typo) append(match.word, CandidateChipType.SPELL, 0.7)
                else append(match.word, CandidateChipType.ABBREV)
            }
            // 三.3B：学习/联系人/剪贴板/表情统一源命中，排在简拼之后、纠错之前。
            // 统一源无结果（开关关闭 / 单源空）时退回 17.4 的联系人直连结果，行为不倒退。
            if (queries.contacts.unifiedWords.isNotEmpty()) {
                queries.contacts.unifiedWords.forEach { (text, type) -> append(text, type) }
            } else {
                queries.contacts.contactsWords.forEach { append(it, CandidateChipType.CONTACT) }
            }
            if (nineKeyDigits == null && !host.englishMode && !host.preeditHadCommittedPart &&
                preedit.startsWith("ns") && org.fcitx.fcitx5.android.data.correction.CorrectionPolicy.read(host.context).near) {
                ExactPhrasePromotion.neighborParticle(preedit)?.let { append(it, CandidateChipType.SPELL, 0.7) }
            }
            queries.correctionWords.forEach { append(it, CandidateChipType.NORMAL) }
            // 二.4：单字拼写建议排在整句纠错之后、补全之前，只建议不自动改字。
            // G6：置信度随 chip 一起下发，供 UI 显示建议强弱。
            queries.spellChips.forEach { append(it.word, CandidateChipType.SPELL, it.confidence) }
            // G50：同音字选错。只在前两名读音相同时、按上文 bigram 判断第二名更该在前时
            // 追加一个「→X」chip；引擎顺序和已上屏内容都不动，用户不点就等于没发生。
            queries.contextCorrectionChip(dedupedTexts.toList(), preedit)?.let { append(it, CandidateChipType.CORRECTION) }
            queries.supplementWords.forEach { append(it, CandidateChipType.NORMAL) }
            // S4-2: a digit run that looks like a date/time/number gets a formatted chip, so
            // "20261125" can be inserted as 2026-11-25 without switching to a symbol keyboard.
            // 九键的 code() 是拼音 T9 编码，不是字面数字，所以 literalDigits=false。
            val digits = NineKeyLocalCandidates.code()
            if (digits == null && !host.englishMode && !host.preeditHadCommittedPart && !host.passwordFieldNow()) {
                ContextOffers.date(preedit)?.let { append(it, CandidateChipType.FORMAT) }
                ContextOffers.convert(preedit)?.let { append(it, CandidateChipType.FORMAT) }
            }
            val formatChips = if (digits != null && digits.length >= 4) {
                CandidateFormatSuggestions.suggest(digits, literalDigits = false)
            } else {
                emptyList()
            }
            formatChips.forEach { append(it.text, CandidateChipType.FORMAT) }
            // G57：数字/单位换算，严格排在 format chip 之后。九键用 code()（含 0/1 才算字面
            // 数字，见 literalDigits）；26 键用剩余 preedit，带 ASCII 单位后缀的串（`100km`）
            // 只会出现在字面 preedit 里。日期/时间 chip 已经解释过同一串时让位，避免
            // `20261125` 同时被读成日期和「2026.11万」。
            UnitConversionSuggestions.suggest(
                digits ?: preedit,
                literalDigits = digits == null,
                hasDateTimeChip = formatChips.any {
                    it.kind == CandidateFormatSuggestions.Kind.DATE ||
                        it.kind == CandidateFormatSuggestions.Kind.TIME
                },
            ).forEach { append(it.text, CandidateChipType.FORMAT) }
            // G58：纯算式候选。`12*3` 里有运算符，不会被数字分组/数量换算接住，所以单独识别，
            // 命中就追加一枚结果 chip（`36`），最多 1 条。用 FORMAT 组与 `ƒ` 前缀，和日期/时间、
            // 单位换算同属「改写类工具 chip」；日期/时间只吃纯数字，和算式不可能同时命中，
            // 因此条内顺序不可观测，不需要为此移动上面的 format 块。九键 code() 不含运算符，
            // 这里实际只会命中 26 键的字面 preedit。
            ArithmeticSuggestions.evaluate(digits ?: preedit)
                ?.let { append(it, CandidateChipType.FORMAT) }
            // G84：号码前缀补全。只追加在格式化建议之后，命中为空就什么都不加。联系人由
            // schedulePhoneContacts 在 IO 线程预取（结果回来会再渲染一次），姓名不进 chip 文本。
            if (digits != null && CandidateChipWiring.looksLikePhoneRun(digits)) {
                queries.contacts.schedulePhoneContacts(digits)
                CandidateChipWiring.phoneChips(digits, queries.contacts.contactPhonePairs)
                    .forEach { append(it, CandidateChipType.NUMBER) }
            }

            // 用户：输入 "@" 后候选栏自动给出邮箱后缀；再敲任何字符就消失（local part 必须非空、
            // 且 preedit 以 @ 结尾）。候选文本是完整地址，因为点一下是整段替换。
            EmailDomainSuggestions.chips(preedit).forEach { append(it, CandidateChipType.EMAIL) }
            // G85：`zhangwei@` 里本地部分本身不唯一（zhang | zhangwei），内核补全本地部分。
            // 只追加在既有 8 条完整地址之后，数量由 CandidateChipWiring 收到 2 域 × 2 = 4 条。
            CandidateChipWiring.lettersBeforeAt(preedit)?.let { letters ->
                CandidateChipWiring.emailLocalChips(letters)
                    .forEach { append(it, CandidateChipType.EMAIL) }
            }
        }
        // `@` 已经上屏（preedit 为空）时给裸后缀；继续打字后 noteCommitted 会把状态清掉。
        if (preedit.isEmpty()) {
            EmailDomainSuggestions.committedChips().forEach { append(it, CandidateChipType.EMAIL) }
        }
        if (allowEmoji) {
            val emoji = EmojiSuggestions.forInput(preedit, nineKeyDigits)
            if (emoji != null) {
                // The engine can already supply the same glyph. Keep a single semantic
                // ticket so EmojiSlot can recognize it even when the native row won dedup.
                if (seen.add(emoji)) {
                    outTexts.add(emoji)
                    outIndices.add(host.emojiAuxIndex)
                } else {
                    val existing = outTexts.indexOf(emoji)
                    if (existing >= 0) outIndices[existing] = host.emojiAuxIndex
                }
                auxChipTypes[host.emojiAuxIndex] = CandidateChipType.EMOJI
            }
        }
        // 二.7：候选条末尾常驻 😊 入口（显示最近用过的表情），点击展开现有的表情窗。
        // 三.1（m01600 A2）：九键同样保留这个入口，让两套键盘的候选条内容一致。
        // The bar can become visible before the first engine page arrives.
        // Never leave a standalone picker ticket in the idle adapter.
        if (allowEmoji && CandidateEmoji.showEntry(host.englishMode, hasCandidates = outTexts.isNotEmpty())) {
            val glyph = CandidateEmoji.entryGlyph(host.recentEmoji)
            if (seen.add(glyph)) {
                outTexts.add(glyph)
                outIndices.add(CandidateEmoji.ENTRY_INDEX)
                auxChipTypes[CandidateEmoji.ENTRY_INDEX] = CandidateChipType.EMOJI
            }
        }
        val ranked = layerCandidates(outTexts.toTypedArray(), outIndices.toIntArray(), frame)
        // Keep the engine winner and every native click index. Promote only a supplemental hit.
        if (daily.isNotEmpty() && ranked.first.size > 2 && ranked.first.size == ranked.second.size) {
            val pos = ranked.first.indexOf(daily.first().word)
            if (pos > 1 && ranked.second[pos] in auxChipTypes) {
                val word = ranked.first[pos]
                val index = ranked.second[pos]
                ranked.first.copyInto(ranked.first, 2, 1, pos)
                ranked.second.copyInto(ranked.second, 2, 1, pos)
                ranked.first[1] = word
                ranked.second[1] = index
            }
        }
        return ranked
    }
}
