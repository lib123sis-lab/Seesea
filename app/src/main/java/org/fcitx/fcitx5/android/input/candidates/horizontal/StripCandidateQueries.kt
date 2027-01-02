/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.data.correction.NeighborCorrection
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import android.content.Context
import android.view.inputmethod.InputConnection
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.correction.SpellChips
import org.fcitx.fcitx5.android.data.correction.SpellSuggest
import org.fcitx.fcitx5.android.data.lm.WordBigram
import org.fcitx.fcitx5.android.data.lm.WordBigramProvider
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.data.ranking.ContextScorer
import org.fcitx.fcitx5.android.data.ranking.ContextScorerLoader
import org.fcitx.fcitx5.android.input.candidates.ContextCorrection
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.data.prefs.CandidateEnhancements
import org.fcitx.fcitx5.android.input.bar.CandidateStripPolicy
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.input.candidates.CommonPhrases
import org.fcitx.fcitx5.android.input.candidates.NeighborKeyVariants
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker

internal class StripCandidateQueries(private val host: Host) {
    interface Host {
        val context: Context
        val service: FcitxInputMethodService
        val preeditComponent: PreeditComponent
        val enhancementPrefs: android.content.SharedPreferences
        val engineTotal: Int
        val engineBaseTexts: Array<String>
        val panelPreedit: String
        val englishMode: Boolean
        val preeditHadCommittedPart: Boolean
        fun requestRender()
        fun pendingWordReady()
        fun t9EnglishActive(): Boolean
    }

    var correctionWords: Array<String> = emptyArray()
    private var correctionPreedit = ""
    private var correctionJob: Job? = null
    private var supplementJob: Job? = null
    private var supplementPreedit: String = ""
    var supplementWords: Array<String> = emptyArray()
    var englishWords: Array<String> = emptyArray()
    var englishPreedit = ""

    /** 一.1 26 键简拼：abbrev-letters.tsv 的懒加载任务，只跑一次，读完重渲染一次。 */
    private var abbrevLoadJob: Job? = null

    /** 最近一次 26 键简拼命中的词（顺序即分数序），用于把整词简拼提到候选条首位。 */
    var abbrevHits: List<String> = emptyList()

    /** m02501 A：口语短语表的一次性后台加载（资产缺失时 CommonPhrases 自带内置表）。 */
    private var commonPhrasesJob: Job? = null

    /** 中英混输：t9-en.txt 英文词表的一次性后台加载任务。 */
    private var latinSuggestJob: Job? = null

    /**
     * 二.4 拼写建议：只在引擎对当前 preedit 给不出候选时提供单字替换 chip。
     * 仅建议、绝不自动改字：chip 只有显式点按才上屏。
     */
    private var spellJob: Job? = null
    private var spellPreedit = ""
    var spellChips: Array<SpellChips.Chip> = emptyArray()

    /** 二.1：26 键上下文打分。实例懒加载一次，绝不每次按键重新 open 模型。 */
    private var contextScorer: ContextScorer? = null
    private var contextScorerJob: Job? = null
    private var contextJob: Job? = null
    var contextReadPending = false
    var contextPreviousText: String? = null
        get() {
            if (!contextReadPending) return field
            contextReadPending = false
            if (!PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)) {
                field = null
                return null
            }
            val service = host.service
            val connection = service.currentInputConnection ?: return null
            val code = host.panelPreedit
            if (!host.englishMode && code.isNotEmpty() && code.all { it in 'a'..'z' } &&
                !host.preeditHadCommittedPart && NineKeyLocalCandidates.preedit() == null) {
                // Editor IPC may wait for the host UI. Publish native candidates now
                // and refresh only the same spelling, connection, cursor and session.
                val owner = service.inputSessionId
                val movement = service.directEditGeneration
                val key = service.keyDispatchEpoch
                contextJob = service.lifecycleScope.launch {
                    val previous = withContext(Dispatchers.IO) {
                        runCatching { connection.getTextBeforeCursor(CONTEXT_WINDOW_CHARS, 0)?.toString() }.getOrNull()
                    }
                    // Some editors echo the composing letters as all text before the cursor.
                    // They add no context, so don't rank and publish the same page again.
                    if (previous.isNullOrBlank() || previous == code || owner != service.inputSessionId || movement != service.directEditGeneration ||
                        key != service.keyDispatchEpoch || connection !== service.currentInputConnection ||
                        code != host.panelPreedit || host.englishMode || !service.isInputViewShown ||
                        !PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo)) return@launch
                    contextJob = null
                    contextPreviousText = previous
                    host.requestRender()
                }
                return null
            }
            field = runCatching {
                connection.getTextBeforeCursor(CONTEXT_WINDOW_CHARS, 0)?.toString()
            }.getOrNull()
            return field
        }
        set(value) {
            contextJob?.cancel()
            contextJob = null
            contextReadPending = false
            field = value
        }

    val auxiliary = StripAuxQueries(host)

    /**
     * G50：同音字选错时返回一条「→X」chip，否则返回 null。
     *
     * 只做一件事：把「前两名读音相同」的候选交给 [ContextCorrection] 用 word-bigram 复核，
     * 第二名更合适时给一条 chip。**不改引擎顺序、不改已上屏内容**，用户不点就等于没发生。
     * 没有上屏上下文、表没装好、读音不同、bigram 没有正证据时一律返回 null。
     */
    fun contextCorrectionChip(candidates: List<String>, preedit: String): String? {
        if (preedit.isBlank() || candidates.size < 2) return null
        if (preedit.length == 1 && SingleSyllableChars.exactCharactersIfReady(preedit) == null) return null
        val table = runCatching { WordBigramProvider.get() }.getOrNull() ?: return null
        if (!table.isLoaded) return null
        val previous = previousWordForCorrection(table, contextPreviousText) ?: return null
        val corrected = runCatching {
            ContextCorrection.correct(preedit, candidates, listOf(previous), bigram = { prev, word ->
                association(table, prev, word)
            })
        }.getOrNull().orEmpty()
        return corrected.firstOrNull()?.let(ContextCorrection::chipText)
    }

    /**
     * G50：`prev → word` 的关联强度（log10 PMI），正数才是「比随机更常见」的正证据。
     *
     * `WordBigram.bigram` 是 log10 P(word|prev)（真词对恒为负），直接拿它跟 0.02 的名次先验
     * 比较没有意义，而且「未见过」也返回 0——正好和「概率为 1」撞车。所以这里减掉
     * `log10 P(word)`：PMI > 0 表示这一对明显强于随机搭配，未登录词（`unigram` 返回哨兵
     * `-7`）和未见过的一对（`bigram` 返回 0）都按 0（无证据）处理。
     */
    private fun association(table: WordBigram, previous: String, word: String): Double {
        val logPair = runCatching { table.bigram(previous, word) }.getOrDefault(0f)
        if (logPair == 0f) return 0.0
        val logWord = runCatching { table.unigram(word) }.getOrDefault(WordBigram.UNKNOWN_UNIGRAM)
        if (logWord <= WordBigram.UNKNOWN_UNIGRAM) return 0.0
        return (logPair - logWord).toDouble()
    }

    /**
     * G50：从「光标前已上屏的文本」里取出上一个词，当 bigram 的左条件。
     *
     * 组词期间部分编辑器会把当前 preedit 也挂在光标前（`这件shi`），所以先掐掉尾部的输入码
     * 和标点；中文没有空格，提交的可能是「我们今天」这样的整串，因此从尾部由长到短找词表
     * 认识的词（与 [ContextScorer] 的取词策略一致）。一个词都不认识就返回 null——宁可不出
     * 纠错，也不拿半截字当上下文。
     */
    private fun previousWordForCorrection(table: WordBigram, previousText: String?): String? {
        var text = previousText.orEmpty()
        if (text.isEmpty()) return null
        var end = text.length
        while (end > 0 && !text[end - 1].isLetterOrDigit()) end--
        while (end > 0 && text[end - 1].code < 0x80) end--
        if (end <= 0) return null
        text = text.substring(0, end).trim()
        if (text.isEmpty()) return null
        // 表里没这个词时 `unigram` 返回哨兵值，据此判断「词表认识它」。
        fun known(word: String): Boolean =
            word.isNotEmpty() && table.unigram(word) > WordBigram.UNKNOWN_UNIGRAM
        if (known(text)) return text
        val longest = minOf(text.length, CORRECTION_CONTEXT_CHARS)
        for (length in longest downTo 1) {
            val suffix = text.substring(text.length - length)
            if (known(suffix)) return suffix
        }
        return null
    }

    fun spellSuggestionsEnabled(): Boolean =
        SpellSuggest.enabled(host.context)

    private fun spellEligibleNow(preedit: String): Boolean =
        CandidateStripPolicy.showSpellChips(
            preedit = preedit,
            engineCandidates = host.engineTotal,
            enabled = spellSuggestionsEnabled(),
            englishMode = host.englishMode,
            // 三.1（m01600 A2）：九键条与 26 键共用同一套 aux chip，拼写建议不再被九键会话抑制。
            nineKeyLocalActive = false
        )

    internal class Search(
        val code: String, val policy: CorrectionPolicy, val editor: InputConnection,
        val session: Long, val edit: Long, val personal: Boolean, val previous: String?,
        val key: Long, var preview: Boolean,
    ) {
        // Adoption runs before the next frame replaces the preview row. Until
        // then a tap/space on that row still belongs to this exact search.
        private val startedAsPreview = preview

        fun ownsOmission(typed: String, epoch: Long, panel: String): Boolean =
            startedAsPreview && code == typed && key == epoch && policy.spelling &&
                (preview || panel == code)

        fun matches(other: Search?) = other != null && code == other.code && policy == other.policy &&
            editor === other.editor && session == other.session && edit == other.edit &&
            personal == other.personal && previous == other.previous && (!preview || key == other.key)

        // Null means no outstanding keyboard preview. Empty means a pending final delete.
        fun current(panel: String, pending: String?, epoch: Long): Boolean =
            if (!preview) code == panel && pending == null
            else key == epoch && code == (pending ?: panel)

        fun adopt(live: Search?, panel: String, pending: String?): Boolean {
            if (live == null || live.preview || !matches(live) || code != panel || pending != null) return false
            preview = false
            return true
        }
    }

    // The panel can prefetch before the bulk event refreshes the cursor window.
    // The same spelling after a cursor move or with a different cue is a new search.
    private fun currentSearch(
        code: String, preview: Boolean = false, epoch: Long = host.service.keyDispatchEpoch,
    ): Search? {
        val editor = host.service.currentInputConnection ?: return null
        val policy = CorrectionPolicy.read(host.context)
        if (!policy.active) return null
        val personal = PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)
        return Search(code, policy, editor, host.service.inputSessionId, host.service.directEditGeneration,
            personal, if (personal && !preview) AdaptiveCorrection.previousContext(contextPreviousText) else null,
            epoch, preview)
    }

    private var lastLetterAt = 0L
    private var lastLength = 0
    private var quietUntil = 0L

    fun onSpellingAdvanced(code: String) {
        val now = android.os.SystemClock.uptimeMillis()
        val gap = if (lastLength + 1 == code.length) now - lastLetterAt else 0L
        lastLetterAt = now
        lastLength = code.length
        quietUntil = now + AdaptiveCorrection.quietPeriod(code.length, gap)
        // A superseded search cannot publish. Cancel before the next native
        // frame, leaving already issued tap tickets and completed hits intact.
        if (adaptiveJob != null && adaptiveSearch?.code != code) resetSearch()
    }

    private var adaptiveJob: Job? = null
    private var adaptiveSearch: Search? = null
    private var adaptiveHits = emptyList<AdaptiveCorrection.Hit>()

    fun hitFor(code: String, word: String): AdaptiveCorrection.Hit? {
        if (adaptiveSearch?.preview == true) return null
        val hit = adaptiveHits.firstOrNull { it.word == word } ?: return null
        return hit.takeIf { adaptiveSearch?.matches(currentSearch(code)) == true }
    }

    fun previewGap(code: String, epoch: Long): String? {
        val job = adaptiveSearch ?: return null
        if (!job.ownsOmission(code, epoch, host.panelPreedit)) return null
        val word = previewOmission(code, adaptiveHits) ?: return null
        return word.takeIf { job.matches(currentSearch(code, preview = job.preview, epoch = epoch)) }
    }

    private fun resetSearch() {
        adaptiveJob?.cancel()
        adaptiveJob = null
        adaptiveSearch = null
        adaptiveHits = emptyList()
    }

    private fun pendingFor(panel: String): String? =
        if (host.preeditComponent.awaitingSuffix(panel)) host.preeditComponent.pendingSpelling else null

    fun corrections(code: String, eligible: Boolean, preview: Boolean = false): List<AdaptiveCorrection.Hit> {
        if (!eligible || code.length !in 3..64 || code.any { it !in 'a'..'z' } ||
            (code.length <= 6 && !SingleSyllableChars.exactCharactersIfReady(code).isNullOrEmpty())) {
            if (adaptiveSearch != null) resetSearch()
            return emptyList()
        }
        val search = currentSearch(code, preview)
        val prior = adaptiveSearch
        if (prior != null && prior.matches(search)) {
            if (preview) return emptyList()
            // The live panel, policy, editor and normalized context have now been checked.
            if (prior.preview && !prior.adopt(search, host.panelPreedit, pendingFor(host.panelPreedit))) return emptyList()
            return adaptiveHits
        }
        resetSearch()
        if (search == null) return emptyList()
        adaptiveSearch = search
        // A unique interior city gap is also the first exit of CorrectionSearch.find.
        // Its literal and ambiguity checks ran when the lexicon was built. Keep this
        // as a secondary option, with the same selection ticket as the delayed path.
        AdaptiveCorrection.immediateLocation(code, search.policy)?.let { hit ->
            adaptiveHits = listOf(hit)
            return if (preview) emptyList() else adaptiveHits
        }
        adaptiveJob = AdaptiveCorrection.schedule(
            host.service.lifecycleScope, host.context, code, search.previous, search.personal, search.policy,
            nine = false, pending = preview,
            quietMs = if (code.length == lastLength && code.length >= 12)
                (quietUntil - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L) else 0L
        ) { suggestions ->
            if (adaptiveSearch !== search) return@schedule
            adaptiveJob = null
            val panel = host.panelPreedit
            val pending = pendingFor(panel)
            if (!search.current(panel, pending, host.service.keyDispatchEpoch) ||
                host.englishMode || host.t9EnglishActive() || host.preeditHadCommittedPart ||
                !search.matches(currentSearch(code, pending != null))) {
                resetSearch()
                return@schedule
            }
            if (suggestions.isNotEmpty()) {
                adaptiveHits = suggestions
                if (pending == null) host.requestRender()
                else if (previewOmission(code, suggestions) != null) host.pendingWordReady()
            } else if (pending != null || !AdaptiveCorrection.ready()) resetSearch() // An unready index is not a definitive miss.
        }
        return emptyList()
    }

    fun clearCorrections(incoming: String? = null) {
        val prior = adaptiveSearch
        if (incoming == null || prior == null || !prior.preview ||
            !prior.current(incoming, pendingFor(incoming), host.service.keyDispatchEpoch)) resetSearch()
        correctionJob?.cancel()
        correctionPreedit = ""
        correctionWords = emptyArray()
        supplementJob?.cancel()
        supplementPreedit = ""
        supplementWords = emptyArray()
        spellJob?.cancel()
        spellPreedit = ""
        spellChips = emptyArray()
    }

    private suspend fun firstCorrection(variant: String): String? = try {
        host.service.nativeSentenceCandidates(variant).firstOrNull()?.takeIf { it.isNotBlank() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    fun scheduleWordQueries(preedit: String) {
        if (host.englishMode) return
        // 二.4: when the preedit cannot be mapped to a word (engine produced nothing for it),
        // spelling suggestions take over: only single-character replacement chips are shown.
        val spellEligible = spellEligibleNow(preedit)
        scheduleSpell(preedit, spellEligible)
        // The adapter also counts auxiliary chips. Only engine totals can decide
        // whether the engine needs supplementation.
        if (spellEligible || !PinyinSupplement.shouldQuery(preedit, host.engineTotal)) {
            supplementJob?.cancel()
            supplementPreedit = ""
            if (supplementWords.isNotEmpty()) {
                supplementWords = emptyArray()
                host.requestRender()
            }
        } else if (preedit != supplementPreedit) {
            supplementJob?.cancel()
            supplementPreedit = preedit
            supplementWords = emptyArray()
            supplementJob = host.service.lifecycleScope.launch {
                delay(60)
                val words = withContext(Dispatchers.Default) { PinyinSupplement.words(preedit) }
                if (supplementPreedit != preedit || host.engineTotal > 2) return@launch
                supplementWords = words.toTypedArray()
                host.requestRender()
            }
        }
        val eligible = !spellEligible && !host.preeditHadCommittedPart &&
            !PasswordFieldPolicy.isPassword(host.service.currentInputEditorInfo) &&
            NeighborCorrection.enabled(host.context) &&
            NeighborCorrection.shouldQuery(preedit, host.engineTotal)
        if (!eligible) {
            correctionJob?.cancel()
            correctionPreedit = ""
            if (correctionWords.isNotEmpty()) {
                correctionWords = emptyArray()
                host.requestRender()
            }
            return
        }
        if (preedit == correctionPreedit) return
        correctionPreedit = preedit
        correctionWords = emptyArray()
        correctionJob?.cancel()
        correctionJob = host.service.lifecycleScope.launch {
            delay(120)
            // 邻键纠错现在对九键本地拼音也常开；引擎已有候选时仍不混入邻键猜测。
            if (host.engineTotal > 0) {
                correctionWords = emptyArray()
                correctionPreedit = ""
                return@launch
            }
            val seen = LinkedHashSet<String>(NeighborCorrection.MAX_VARIANTS)
            // Only the native fallback requires an empty engine. Round-robin
            // suggestions so an early neighbor hit cannot starve other edits.
            val variants = linkedSetOf<String>()
            val policy = CorrectionPolicy.read(host.context)
            val streams = listOf(
                if (policy.near) NeighborKeyVariants.variants(preedit) else emptyList(),
                if (policy.near) NeighborCorrection.variants(preedit) else emptyList(),
                if (policy.spelling) EditDistanceCorrection.variants(preedit) else emptyList())
            for (i in 0 until streams.maxOf { it.size })
                for (stream in streams) stream.getOrNull(i)?.let(variants::add)
            for (variant in variants.take(36)) {
                if (seen.size >= NeighborCorrection.MAX_VARIANTS || host.engineTotal > 0) break
                ensureActive()
                if (!policy.blockedPair(preedit,variant)) firstCorrection(variant)?.let(seen::add)
            }
            ensureActive()
            if (correctionPreedit != preedit || host.engineTotal > 0 || policy != CorrectionPolicy.read(host.context)) return@launch
            correctionWords = seen.toTypedArray()
            host.requestRender()
        }
    }

    /**
     * 二.4: publish at most three single-character replacement chips for a short lowercase preedit
     * the engine could not resolve. Suggestion-only: [SpellSuggest.autocorrect] is read so the
     * setting takes part, but nothing is ever rewritten without an explicit chip tap.
     */
    fun scheduleSpell(preedit: String, eligible: Boolean) {
        if (!eligible || !spellSuggestionsEnabled()) {
            spellJob?.cancel()
            spellPreedit = ""
            host.preeditComponent.clearSpellMarks()
            if (spellChips.isNotEmpty()) {
                spellChips = emptyArray()
                host.requestRender()
            }
            return
        }
        if (preedit == spellPreedit && (spellJob?.isActive == true || spellChips.isNotEmpty())) return
        spellPreedit = preedit
        spellJob?.cancel()
        spellJob = host.service.lifecycleScope.launch {
            delay(150)
            if (!spellSuggestionsEnabled()) {
                scheduleSpell(preedit, eligible = false)
                return@launch
            }
            val suggestions = withContext(Dispatchers.Default) {
                SpellSuggest.suggest(preedit)
            }
            if (spellPreedit != preedit || host.panelPreedit != preedit) return@launch
            val words = SpellChips.collect(
                preedit = preedit,
                engineCandidates = host.engineTotal,
                enabled = true,
                autocorrect = SpellSuggest.autocorrect(host.context),
                suggestions = suggestions
            )
            if (spellPreedit != preedit) return@launch
            if (!spellSuggestionsEnabled()) {
                scheduleSpell(preedit, eligible = false)
                return@launch
            }
            host.preeditComponent.showSpellSuggestions(suggestions)
            spellChips = words.toTypedArray()
            if (words.isNotEmpty()) {
                // 只出单字替换：整句纠错/补全不挤进同一帧候选栏。
                correctionJob?.cancel()
                correctionPreedit = ""
                correctionWords = emptyArray()
                supplementJob?.cancel()
                supplementPreedit = ""
                supplementWords = emptyArray()
            }
            host.requestRender()
        }
    }

    /**
     * 二.1: at most one context-scoring reorder per render, applied to the merged engine page.
     * The reorder is stable and only reorders text/index pairs; it never changes membership, so
     * the engine index carried by each chip stays valid for taps.
     */
    fun orderByContext(
        texts: Array<String>,
        indices: IntArray,
    ): Pair<Array<String>, IntArray> {
        if (texts.size < 2) return texts to indices
        if (indices.size != texts.size) return texts to indices
        if (host.t9EnglishActive()) return texts to indices
        if (NineKeyLocalCandidates.preedit() != null || NineKeyLocalCandidates.hasLocalChips()) {
            return texts to indices
        }
        val scorer = ensureContextScorer() ?: return texts to indices
        if (!scorer.hasModel || !scorer.enabled) return texts to indices
        val input = texts.toList()
        val reranked = runCatching { scorer.rerankWords(contextPreviousText, input) }
            .getOrNull() ?: return texts to indices
        // ContextScorer 的契约：没有候选吃到加成时返回传入的同一个 list，这一帧就不用动。
        if (reranked === input) return texts to indices
        if (reranked.size != texts.size) return texts to indices
        val position = HashMap<String, Int>(texts.size * 2)
        texts.forEachIndexed { i, word -> if (position.put(word, i) != null) return texts to indices }
        val ordered = IntArray(texts.size)
        for (i in reranked.indices) {
            ordered[i] = position[reranked[i]] ?: return texts to indices
        }
        val moved = ordered.indices.any { ordered[it] != it }
        if (!moved) return texts to indices
        return Array(texts.size) { texts[ordered[it]] } to IntArray(indices.size) { indices[ordered[it]] }
    }

    /** 二.1: lazily opens the bigram backend once; null while it is still loading (or absent). */
    private fun ensureContextScorer(): ContextScorer? {
        contextScorer?.let { return it }
        if (contextScorerJob != null) return null
        if (!contextScoringEnabled()) return null
        contextScorerJob = host.service.lifecycleScope.launch(Dispatchers.IO) {
            val scorer = runCatching { ContextScorerLoader.open(host.context) }.getOrNull()
            withContext(Dispatchers.Main) {
                contextScorerJob = null
                if (scorer != null) {
                    contextScorer = scorer
                    host.requestRender()
                }
            }
        }
        return null
    }

    private fun contextScoringEnabled(): Boolean = runCatching {
        val prefs = host.context.getSharedPreferences(
            CandidateEnhancements.PREF_FILE,
            Context.MODE_PRIVATE
        )
        prefs.getBoolean(CandidateEnhancements.PREF_CONTEXT_SCORING, true)
    }.getOrDefault(true)

    /** m03782: exact-code curated phrase promotion, default on (`candidate_enhancements/prefer_phrase`). */
    fun preferPhraseEnabled(): Boolean = runCatching {
        host.enhancementPrefs.getBoolean(CandidateEnhancements.PREF_PREFER_PHRASE, true)
    }.getOrDefault(true)

    /** 26 键整句解码（`ni'hao` -> 你好）：默认开，可在候选与展开里关掉。 */
    fun sentenceDecodeEnabled(): Boolean = runCatching {
        val prefs = host.context.getSharedPreferences(
            CandidateEnhancements.PREF_FILE,
            Context.MODE_PRIVATE
        )
        prefs.getBoolean(PREF_SENTENCE_DECODE, true)
    }.getOrDefault(true)

    val sentences = StripSentenceQueries(host, ::sentenceDecodeEnabled)

    fun clearCandidateRefinements(incoming: String? = null) {
        contextJob?.cancel()
        contextJob = null
        clearCorrections(incoming)
        sentences.clear()
    }

    fun scheduleEnglish(preedit: String) {
        if (preedit.isEmpty() || preedit.length < 2 || !preedit.all { it in 'a'..'z' || it in 'A'..'Z' }) {
            englishWords = emptyArray()
            englishPreedit = ""
            host.requestRender()
            return
        }
        if (preedit == englishPreedit && englishWords.isNotEmpty()) return
        englishPreedit = preedit
        if (!T9EnglishSuggestions.isLoaded()) {
            englishWords = emptyArray()
            val owner = host.service.inputSessionId
            host.service.lifecycleScope.launch(Dispatchers.IO) {
                T9EnglishSuggestions.load(host.context)
                withContext(Dispatchers.Main) {
                    if (owner == host.service.inputSessionId && englishPreedit == preedit && host.t9EnglishActive()) {
                        englishWords = T9EnglishSuggestions.suggest(preedit, 6).toTypedArray()
                        host.requestRender()
                    }
                }
            }
        } else {
            englishWords = T9EnglishSuggestions.suggest(preedit, 6).toTypedArray()
            host.requestRender()
        }
    }

    /**
     * R1: reorder [texts] by the personal boost for [code] while keeping every chip's native index
     * aligned. Returns null when the order would not change, so allocation stays off the hot path.
     */
    fun rankCandidates(
        texts: Array<String>,
        nativeIndices: IntArray,
        code: String
    ): Pair<Array<String>, IntArray>? {
        if (texts.size != nativeIndices.size) return null
        // 同词多次出现（不同读音/不同来源）时，按文本重映射会拿错 index，点按表现为“没反应”；
        // 这种页直接跳过重排，用引擎原序。
        if (texts.size != texts.toSet().size) return null
        val ranker = runCatching { UserCandidateRanker.get(host.context) }.getOrNull() ?: return null
        val ordered = runCatching { ranker.reorder(texts.toList(), code) }.getOrNull()
            ?: return null
        if (ordered.size != texts.size || ordered == texts.toList()) return null
        if (ordered.first() != texts.first() && code.length >= 6 && code.all { it in 'a'..'z' } &&
            texts.first().length >= 3 && ordered.first().length >= 3 &&
            ranker.confirmedSpelling(code, listOf(ordered.first())) == null) return null
        val tickets = HashMap<String, Int>(texts.size * 2)
        texts.forEachIndexed { index, word -> tickets[word] = nativeIndices[index] }
        val indices = IntArray(ordered.size)
        ordered.forEachIndexed { position, word ->
            indices[position] = tickets.remove(word) ?: return null
        }
        return ordered.toTypedArray() to indices
    }

    /**
     * 一.1 26 键简拼：短串在引擎候选不足时追加。较长的纯声母串仍查询精确简拼，
     * 因为满页引擎候选也可能大多只覆盖当前输入的前半段。
     *
     * 九键本地候选、英文模式不查询；索引懒加载，首次命中只触发一次后台读取，读完重渲染一次。
     */
    fun abbrevCandidates(preedit: String, shownCandidates: Int, nineKeyLocalActive: Boolean): List<String> {
        abbrevHits = emptyList()
        if (SingleSyllableChars.preferLiteralReading(preedit)) return emptyList()
        if (!CandidateStripPolicy.showAbbrevChips(preedit, shownCandidates, nineKeyLocalActive, host.englishMode)) {
            return emptyList()
        }
        if (!PinyinAbbrevIndex.isLoaded()) {
            ensureAbbrevLoaded()
            return emptyList()
        }
        val words = PinyinAbbrevIndex.candidates(preedit).map { it.first }
        abbrevHits = words
        // 三.1 收藏：被收藏（置顶）的简拼词在本缩写里排最前，收藏才有可见效果。
        val pinned = runCatching { PinnedCandidates.words(host.context, preedit) }.getOrDefault(emptyList())
        return if (pinned.isEmpty()) words else words.sortedByDescending { it in pinned }
    }

    fun ensureAbbrevLoaded() {
        if (abbrevLoadJob != null) return
        abbrevLoadJob = host.service.lifecycleScope.launch(Dispatchers.IO) {
            PinyinAbbrevIndex.load(host.context)
            withContext(Dispatchers.Main) {
                abbrevLoadJob = null
                host.requestRender()
            }
        }
    }

    /**
     * m02501 A：口语短语表只读一次。资产 `ranking/common-phrases.tsv` 由 ranking-memory 维护；
     * 资产还没打包时 [CommonPhrases] 用内置 30 条兜底，读完重渲染一次即可把「行吧」补上。
     */
    fun ensureCommonPhrasesLoaded() {
        if (commonPhrasesJob != null) return
        commonPhrasesJob = host.service.lifecycleScope.launch(Dispatchers.IO) {
            CommonPhrases.load(host.context)
            withContext(Dispatchers.Main) {
                commonPhrasesJob = null
                host.requestRender()
            }
        }
    }

    /**
     * m0xxxx 中英混输：t9-en 英文词表的一次性后台加载。加载完成后重渲染一次，让“英文精确
     * 命中”的那一帧补上；加载前仍可给出「原样上屏」候选，不会空窗。
     */
    fun ensureT9EnglishLoaded() {
        if (T9EnglishSuggestions.isLoaded() || latinSuggestJob != null) return
        latinSuggestJob = host.service.lifecycleScope.launch(Dispatchers.IO) {
            T9EnglishSuggestions.load(host.context)
            withContext(Dispatchers.Main) {
                latinSuggestJob = null
                host.requestRender()
            }
        }
    }
}
