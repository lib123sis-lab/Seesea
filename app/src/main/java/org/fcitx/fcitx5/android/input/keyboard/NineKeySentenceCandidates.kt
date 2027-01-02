/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import org.fcitx.fcitx5.android.core.NineKeyPerf
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.data.correction.NeighborCorrection
import org.fcitx.fcitx5.android.data.ranking.ContextScorer
import org.fcitx.fcitx5.android.data.ranking.ContextScorerLoader
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import org.fcitx.fcitx5.android.input.candidates.CommonReadings
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePoolStamp
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePoolStore
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyCharacters
import org.fcitx.fcitx5.android.input.candidates.NineKeyInitialsFilter
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.NineKeySlotMemo
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.fcitx.fcitx5.android.input.candidates.NineKeyUsage
import org.fcitx.fcitx5.android.input.candidates.NineKeyWholeWord
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.ninekey.NineKeyInitialsHint
import org.fcitx.fcitx5.android.input.ninekey.NineKeySessionRetention
import org.fcitx.fcitx5.android.utils.EditorIdentity
import timber.log.Timber

/** Own the recall cache, pending corrections and published pool for this keyboard. */
internal class NineKeySentenceCandidates(
    private val keyboard: NineKeySentenceKeyboard,
    private val session: NineKeySessionBuffer,
    private val column: NineKeySplitColumn,
    private val readings: NineKeyCandidateReadings,
) {
    private val context get() = keyboard.context
    private val digitBuffer get() = session.digits
    private val sideColumn get() = keyboard.sideColumn
    private companion object {
        const val CANDIDATE_MEMO_CAPACITY = 8
    }

    private val plans = NineKeySentencePlans(
        keyboard, { digitBuffer }, readings::segmentReading, keyboard::fixtureTimingActive, keyboard::scheduleRefinement
    )

    val expandedRecall = NineKeyExpandedRecall(keyboard, { digitBuffer }) {
        invalidateRanking()
        keyboard.scheduleRefinement()
    }

    private val recall = NineKeyLocalRecall(
        context, readings.lookup, readings::initialsOfWord, ::activeContextScorer, expandedRecall::warmPrefix
    )

    /** #1: local chips rendered by the last publish, mapped to the text a format chip commits. */
    val formatCommit = HashMap<String, String>()

    /**
     * P：八表取词结果的小 LRU。取词是整个发布里最贵的一段（8+ 次表查询 + 逐候选读音编码），
     * 同一串的二次发布不该重算；上屏、忘记词汇、词库换代都会让它整体失效。
     *
     * 279：同样从单槽升到 [CANDIDATE_MEMO_CAPACITY] 槽，覆盖「退格再打回」与左列回选。
     * 空结果依旧不缓存 —— 那往往只是词库还没就绪。
     */
    private val candidateMemo =
        NineKeySlotMemo<List<String>>(capacity = CANDIDATE_MEMO_CAPACITY)

    /** I: the digit run whose input-to-candidates timer is already running (perf only). */
    private var perfInputBuffer: String? = null

    /**
     * 二.1: 上下文打分器（bigram 资源，5.6 MB）。它只参与候选条最后
     * 一步的重排，不参与 S3 预测，所以即使「下一词预测」在设置里被关掉也照样能加载。加载走
     * [warmContextScorer] 的后台线程；未就绪时 [activeContextScorer] 返回 null，候选条原序。
     */
    @Volatile
    private var contextScorer: ContextScorer? = null
    private var contextScorerLoadAttempted = false

    /**
     * 设置项 `candidate_enhancements/context_scoring` 的快照（在 [onAttach] 读一次）。关闭时
     * 候选主路径只多一次 null 判断，不读 pref、不碰 bigram 资源，零开销。
     */
    private var contextScoringOn = false

    /** Single-syllable character sources are loaded only for a matching explicit split. */
    private fun readingAwareCandidates(
        candidates: List<String>,
        buffer: String,
        fullReading: (String) -> String?,
    ): List<String> {
        val picked = session.pickedSegmentation ?: return candidates
        return NineKeyReadingSelection.filter(buffer, picked.syllables, candidates, fullReading, readings::readingOf) { reading ->
            val exact = SingleSyllableChars.exactCharactersIfReady(reading)?.toHashSet()
            val ranked = NineKeyLocalCandidates.exactReadingExtra.value
                ?.takeIf { it.code == buffer && it.reading == reading }?.words.orEmpty()
            NineKeyReadingSelection.Characters(
                exact, NineKeyCharacters.current()?.entries(buffer).orEmpty() + ranked, keyboard.hiddenWords()
            )
        }
    }

    fun resetContextScoring() {
        NineKeyRanking.installBigramScorer(null)
        // 视图销毁时撤掉提交对加成：下一次 attach 会重新装，而静态对象不该长期持有键盘闭包。
        NineKeyRanking.installPairBonus(null)
        // 二.1：打分器本身留着（5.6 MB 的解析不必每次 detach/attach 重做），只让下一次 attach
        // 在它仍为空时再试一次加载。
        contextScorerLoadAttempted = false
    }

    /**
     * 二.1: 在后台线程解析 bigram 模型：解析完成前候选条保持原序，完成后
     * post 回主线程重发一次当前候选，让这一屏立刻看到上下文加成（与 [lexiconReadyListener] 的
     * 「表就绪后 republish」是同一套路）。
     */
    private fun warmContextScorer() {
        if (!contextScoringOn || contextScorer != null || contextScorerLoadAttempted) return
        contextScorerLoadAttempted = true
        Thread({
            val loaded = runCatching { ContextScorerLoader.open(context) }.getOrNull()
                ?: return@Thread
            keyboard.post {
                contextScorer = loaded
                invalidateCandidateMemo()
                lastPublishSignature = null
                keyboard.scheduleRefinement()
            }
        }, "ninekey-context-scorer").start()
    }

    /** 候选主路径用的打分器；设置项关闭或模型未就绪时返回 null（= 原序）。 */
    private fun activeContextScorer(): ContextScorer? =
        if (contextScoringOn) contextScorer else null

    fun attach(enableContextScoring: Boolean) {
        contextScoringOn = enableContextScoring
        warmContextScorer()
    }

    fun detach() {
        // Expanded candidates retain their published commit handler.
        if (adaptiveHits.isEmpty() && adaptiveCode.isNotEmpty()) {
            resetAdaptive()
            lastPublishSignature = null
        }
    }

    fun invalidateSelection() {
        candidatePool.invalidate()
        invalidateCandidateMemo()
    }

    fun invalidateRanking() {
        invalidateCandidateMemo()
        candidatePool.invalidate()
        lastPublishSignature = null
    }

    fun clearRun() {
        plans.invalidateSegments()
        invalidateCandidateMemo()
        perfInputBuffer = null
    }

    /**
     * P：取词结果的缓存。同一串的二次发布直接复用上一次的候选列表，不再重跑八表查询与
     * 逐候选读音编码。279 起保留最近 [CANDIDATE_MEMO_CAPACITY] 个键（退格再打回、左列回选），
     * 只缓存非空结果——空表往往只是词库还没就绪，缓存它会让候选条一直空着。
     */
    private fun cachedLocalCandidates(
        buffer: String,
        ordered: List<NineKeySegmenter.Segmentation>,
        lexicon: NineKeyLexicon.Snapshot?,
        probe: NineKeyLocalProbe?,
    ): List<String> {
        val key = lexicon?.let { buildCandidateMemoKey(buffer, ordered, it) }
        if (key != null) {
            candidateMemo.cachedValue(key)?.let {
                probe?.mark("memoHit")
                return it
            }
        }
        probe?.mark("memoMiss")
        val fresh = recall.localCandidates(
            session.selectedLetter, column.mixedFallback, session.lastCommittedWord, buffer, ordered, probe
        )
        if (key != null && fresh.isNotEmpty()) {
            candidateMemo.put(key, fresh)
        }
        return fresh
    }

    /**
     * 取词缓存的键：所有会改变结果的输入都要进来 —— 数字串、词库代数与表大小（换代/分片就绪）、
     * 选中切分与切分个数（[ordered] 的第一条由左栏选择决定）、fuzzy 开关、前文、
     * 单选字母页、隐藏词集合（「忘记词汇」）。
     */
    private fun buildCandidateMemoKey(
        buffer: String,
        ordered: List<NineKeySegmenter.Segmentation>,
        lexicon: NineKeyLexicon.Snapshot,
    ): String = buildString(64) {
        append(buffer)
        append('|').append(NineKeyLexicon.generation())
        append('|').append(lexicon.index.size)
        append('|').append(lexicon.full.size)
        append('|').append(ordered.hashCode())
        append('|').append(column.mixedFallback)
        append('|').append(System.identityHashCode(activeContextScorer()))
        append('|').append(System.identityHashCode(NineKeyCharacters.current()))
        append('|').append(System.identityHashCode(NineKeySyllables.current()))
        append('|').append(column.selected)
        append('|').append(CorrectionPolicy.read(context,true).hashCode())
        append('|').append(session.lastCommittedWord?.hashCode() ?: 0)
        append('|').append(session.selectedLetter?.code ?: -1)
        // B：左列点选的切分/拼音会改变取词顺序（orderedForPicks），缓存的键必须带上它们，
        // 否则点完 `gan ba` 还会拿到点之前那一池。
        append('|').append(session.pickedSegmentation?.initials)
        append('|').append(session.pickedInitials)
        append('|').append(session.pickedReading)
        session.sideReading?.let { append('|').append(it.preview) }
        append('|').append(System.identityHashCode(keyboard.hiddenWords()))
        // 审计补丁 ③：取词路径会用 NineKeyUsage.ranking(buffer) 把「反复选过的词」提前（F1/F7）。
        // 每次按键都把那 6 个词 join 成字符串会白白分配；改为读全局 revision（有上屏/清空即 +1），
        // 失效语义不变，热路径只剩一次 volatile 读。
        append('|').append(NineKeyUsage.revision())
    }

    /** 上屏、忘记词汇、词库换代之后取词结果不再可信。 */
    fun invalidateCandidateMemo() {
        candidateMemo.invalidate()
    }

    /**
     * Signature of the last full publish. Everything the strip/side column shows is a pure
     * function of these inputs, so a second publish with an identical signature can be skipped
     * entirely. Rapid typing fires several publishes per keystroke (the key itself, the ready
     * listener, the DP result, the segmentation plan); only the first one changes anything.
     */
    var lastPublishSignature: String? = null

    /**
     * B：本条候选的唯一池。只要 [publishSignature] 变了，旧池立即作废、整轮重算，绝不把
     * 上一串的候选留在条上（`wuyu` 出「徐徐 / 专题研讨」就是旧池复用）。
     */
    val candidatePool = NineKeyCandidatePoolStore()

    private var adaptiveJob: Job? = null
    private var adaptiveCode = ""
    private var adaptivePolicy: CorrectionPolicy? = null
    private var adaptiveHits = emptyList<AdaptiveCorrection.Hit>()
    private var adaptiveEpoch = 0L
    private var adaptiveOwner: EditorIdentity? = null
    private var adaptivePersonal = false

    private fun ownsCorrection(owner: EditorIdentity? = adaptiveOwner): Boolean {
        val service = keyboard.imeService() ?: return false
        return owner != null && owner === adaptiveOwner &&
            owner.matches(service.inputSessionId, service.directEditGeneration, service.currentInputConnection) &&
            adaptivePersonal == (keyboard.currentLearningSession() != null)
    }

    fun resetAdaptive() {
        adaptiveJob?.cancel()
        adaptiveJob = null
        adaptiveEpoch++
        adaptiveOwner = null
        adaptiveCode = ""
        adaptiveHits = emptyList()
    }

    // Main-thread snapshot only. Keep the completed code, even for empty
    // results, so a DP refresh or our own publication cannot resubmit it.
    private fun corrections(code: String, eligible: Boolean): List<AdaptiveCorrection.Hit> {
        val service = keyboard.imeService()
        val connection = service?.currentInputConnection
        if (!eligible || code.length !in 4..64 || service == null || connection == null ||
            !keyboard.isAttachedToWindow || !NeighborCorrection.enabled(context) ||
            org.fcitx.fcitx5.android.input.PasswordFieldPolicy.isPassword(service.currentInputEditorInfo)) {
            if (adaptiveCode.isNotEmpty()) resetAdaptive()
            return emptyList()
        }
        val policy = CorrectionPolicy.read(context,true)
        if (adaptiveCode == code && adaptivePolicy == policy && ownsCorrection()) return adaptiveHits
        adaptivePolicy = policy
        resetAdaptive()
        adaptiveCode = code
        val epoch = adaptiveEpoch
        val owner = EditorIdentity(service.inputSessionId, service.directEditGeneration, connection)
        adaptiveOwner = owner
        val personal = keyboard.currentLearningSession() != null
        adaptivePersonal = personal
        adaptiveJob = AdaptiveCorrection.schedule(
            service.lifecycleScope, context, code, session.lastCommittedWord.takeIf { personal }, personal, policy, nine = true
        ) { hits ->
            if (epoch != adaptiveEpoch) return@schedule
            if (!keyboard.isAttachedToWindow || digitBuffer != code || !ownsCorrection(owner) ||
                policy != CorrectionPolicy.read(context, true)) {
                resetAdaptive()
                return@schedule
            }
            if (hits.isEmpty() && !AdaptiveCorrection.ready()) {
                resetAdaptive()
                return@schedule
            }
            adaptiveHits = hits
            if (hits.isNotEmpty()) {
                lastPublishSignature = null
                candidatePool.invalidate()
                keyboard.scheduleRefinement()
            }
        }
        return emptyList()
    }

    private val pendingSyllables = NineKeySyllables(emptyMap())

    private fun publishSignature(buffer: String): String {
        val lexicon = NineKeyLexicon.current()
        return NineKeyCandidatePoolStamp.of(
            buffer = buffer,
            generation = NineKeyLexicon.generation(),
            indexSize = lexicon?.index?.size ?: 0,
            fullSize = lexicon?.full?.size ?: 0,
            selectedSegmentation = column.selected,
            selectedLetter = session.selectedLetter?.code ?: -1,
            pickedInitials = session.pickedInitials,
            pickedReading = session.pickedReading,
            pickedSplit = session.pickedSegmentation?.initials,
            hiddenIdentity = System.identityHashCode(keyboard.hiddenWords()),
            usageRevision = NineKeyUsage.revision(),
            dpBuffer = plans.dpCacheBuffer,
            dpSize = plans.dpCacheResult.size,
            planRevision = plans.planRevision,
        ) + when {
            lexicon == null -> "|loading"
            buffer.length in 4..64 -> "|${CorrectionPolicy.read(context, true)}"
            else -> "|literal"
        }
    }

    /** B：当前输入的候选指纹（与 [candidatePool] 的 stamp 同源）。 */
    internal fun stamp(): String = publishSignature(NineKeyCandidateRules.digitsOnly(digitBuffer))

    private fun beginPublication(buffer: String, forceSideColumn: Boolean): Boolean {
        // 整条候选快照复用：签名不变就不重算、不重画。空串（上屏/清空后）永远放行，避免把
        // “清空候选条”这种一次性状态也跳掉；音节高亮切换用 forceSideColumn 绕过它。
        if (buffer.isNotEmpty()) {
            val signature = publishSignature(buffer)
            if (!forceSideColumn && signature == lastPublishSignature &&
                candidatePool.stampMatches(signature) &&
                NineKeySessionRetention.canReuseStrip(buffer, NineKeyLocalCandidates.code(),
                    NineKeyLocalCandidates.texts().isNotEmpty(), NineKeyLocalCandidates.isPredictionPage())
            ) return false
            if (!candidatePool.stampMatches(signature)) {
                // The published page includes async plans. Raw recall has a separate key;
                // discard the stale page but keep valid lookups for the same run.
                candidatePool.invalidate()
            }
            lastPublishSignature = signature
        } else {
            lastPublishSignature = null
            candidatePool.invalidate()
        }
        return true
    }

    /** Bind delayed selections to the editor and movement that produced the correction. */
    private fun pageCommit(
        buffer: String, added: List<AdaptiveCorrection.Hit>, shortcutWords: Set<String>
    ): (String) -> Unit {
        val publishedEpoch = adaptiveEpoch
        val owner = adaptiveOwner
        return { text ->
            val correction = added.firstOrNull { it.word == text }
            if (correction == null || (publishedEpoch == adaptiveEpoch && buffer == digitBuffer &&
                    ownsCorrection(owner) &&
                    adaptivePolicy == CorrectionPolicy.read(context, true) && !HiddenCandidates.isHidden(text))) {
                keyboard.commits.commitLocalCandidate(buffer, text, text in shortcutWords || correction != null, correction)
            }
        }
    }

    fun publish(fixtureActionNs: Long, forceSideColumn: Boolean) {
        val buffer = NineKeyCandidateRules.digitsOnly(digitBuffer)
        if (adaptiveCode.isNotEmpty() && adaptiveCode != buffer) resetAdaptive()
        NineKeyLocalCandidates.exactReadingExtra.value?.let {
            if (it.code != buffer || it.reading != session.pickedReading) NineKeyLocalCandidates.clearExactReadingExtra()
        }
        if (buffer.isNotEmpty()) keyboard.isActive = true
        // 用户反馈 ②③：九键的 preedit 在本地音节串阶段引擎侧是空的，右列两态改由本地 buffer
        // 驱动；否则 onPreeditUpdate(text) 的 text.isEmpty() 会一直把图标画成「空闲」。
        keyboard.refreshRightColumnKey(composing = buffer.isNotEmpty())
        if (!beginPublication(buffer, forceSideColumn)) return
        // I: start the timer once per digit run, before segmentation/publish work, not on every
        // republish (a commit would otherwise reset the measurement it just ended).
        if (buffer.isNotEmpty() && buffer != perfInputBuffer) {
            perfInputBuffer = buffer
            NineKeyPerf.beginInput()
        }
        // A finished run publishes an empty buffer once; the next run must start a fresh timer
        // even when it happens to reuse the same digits.
        if (buffer.isEmpty()) perfInputBuffer = null
        val syllables = NineKeySyllables.current() ?: pendingSyllables
        val selection = session.sideReading
        if (selection != null) {
            if (selection.validFor(buffer) && session.pickedReading == selection.syllables.joinToString("")) {
                if (adaptiveCode.isNotEmpty()) resetAdaptive()
                if (keyboard.splits.publishSideReading(selection)) return
            }
            session.sideReading = null
        }
        val recall = recallWords(buffer, syllables)
        val page = NineKeyPageComposer(
            rankingHost, sideColumn, plans, readings, formatCommit, recall,
            column.segmentations, column.mixedFallback, session.pickedInitials, session.pickedReading, session.pickedSegmentation, session.selectedLetter,
            session.localSyllableOverride, session.lastCommittedWord, contextScoringOn,
        )
        if (page.preedit.overrideText == null) session.localSyllableOverride = null
        val ranked = NineKeyPageRanking(
            rankingHost, recall, page.hints, page.words, page.strip, page.spelling, page.preedit,
            session.pickedInitials, session.pickedReading, session.pickedSegmentation, session.localSyllableOverride,
            session.lastCommittedWord, contextScoringOn,
        ).rank()
        column.render(page, ranked)
        publishPage(page, ranked, fixtureActionNs)
    }

    private val rankingHost = NineKeyPageRanking.Host(
        session = session,
        hiddenWords = keyboard::hiddenWords,
        readingDigits = readings::readingDigits,
        corrections = ::corrections,
        currentLearningSession = keyboard::currentLearningSession,
        pinnedWords = { PinnedCandidates.words(context, it) },
        orderPinned = { code, words -> PinnedCandidates.order(context, code, words) },
        filterWords = HiddenCandidates::filterWords,
        isHidden = HiddenCandidates::isHidden,
        sharedMove = { words, code -> UserCandidateRanker.get(context).sharedMove(words, code) },
        selectionSlots = { code, eligible -> UserCandidateRanker.get(context).selectionSlots(code, eligible) },
    ) { buffer, literalText ->
        val raw = literalText ?: literalCandidate(buffer, column.segmentations)
        val label = LITERAL_CANDIDATE_PREFIX + raw
        NineKeyLocalCandidates.setLiteralFallback(raw, label)
        NineKeyLocalCandidates.setPlaceholder(null)
        listOf(label)
    }

    private fun recallWords(buffer: String, syllables: NineKeySyllables): NineKeyRecall {
        val splitRecall = column.recall(buffer, syllables.takeUnless { it === pendingSyllables }, session.pickedSegmentation)
        val pickedSeg = splitRecall.picked
        val lexicon = NineKeyLexicon.current()
        val pinyinLookup = readings.lookup
        val rawCandidates = if (buffer.isEmpty()) {
            emptyList()
        } else {
            // 卡顿整改：取词是整个 publish 里最贵的一段（8+ 次表查询 + 逐候选编码），单独计时。
            // P：同一串的二次发布（预测/整句 DP/分词计划就绪）复用上一次的取词结果。
            NineKeyPerf.timedMicros("publish.local") {
                val probe = if (org.fcitx.fcitx5.android.BuildConfig.DEBUG) {
                    NineKeyLocalProbe.start(keyboard.imeService()?.currentInputEditorInfo?.packageName)
                } else null
                try {
                    cachedLocalCandidates(buffer, splitRecall.splits, lexicon, probe)
                } finally {
                    probe?.finish()
                }
            }
        }
            // “忘记词汇”把词写进 HiddenCandidates，但本地候选是从词表重算的；不过滤的话下一次
            // 按键（甚至同一个 composition 的重画）就会把它又放回来。没有隐藏词时（绝大多数
            // 用户）直接复用同一个列表，省掉每键一次 filterNot 的分配。
            .let { words ->
                val hidden = keyboard.hiddenWords()
                if (hidden.isEmpty()) words else words.filterNot { it in hidden }
            }
        val candidates = NineKeyInitialsHint.preferRepeatedCandidates(rawCandidates, buffer, pinyinLookup)
        // #3: after the user taps `du`/`fu`, show the candidates that actually read that way.
        // m02501 C: a split tap filters by that split's full reading (gan ba != gao ba), while a
        // letter/initials tap keeps the initials filter. Both run before the reading-aware pass.
        val explicitFilter = session.pickedReading ?: session.pickedInitials
        val selectedReadings = if (pickedSeg != null || explicitFilter != null) {
            NineKeyWholeWord.matchingReadings(
                lexicon?.full?.exactEntries(buffer).orEmpty(), pickedSeg?.syllables, explicitFilter
            )
        } else emptyMap()
        val commonIndex = CommonReadings.current
        val fullReading: (String) -> String? = { word ->
            selectedReadings[word] ?: commonIndex.readingOf(word, buffer) ?: readings.fullPinyinOf(word) ?: readings.readingOf(word)
        }
        fun acceptsReading(word: String): Boolean = when {
            pickedSeg != null -> NineKeyInitialsFilter.matchesSegmentation(fullReading(word), pickedSeg.syllables)
            explicitFilter != null -> NineKeyInitialsFilter.matches(fullReading(word), explicitFilter)
            else -> true
        }
        // Single characters may have a second reading available only from the syllable table.
        val filteredCandidates = if (pickedSeg == null && explicitFilter != null) {
            candidates.filter(::acceptsReading)
        } else candidates
        val chosenParts = pickedSeg?.syllables?.takeIf { it.size > 1 && it == session.localSyllableOverride }
        val finalCandidates = if (chosenParts != null) {
            NineKeySideReading.matchingWords(
                chosenParts, filteredCandidates, selectedReadings, commonIndex.exactWords(buffer), keyboard.hiddenWords(), fullReading
            ).ifEmpty { NineKeySideWords.composeReading(chosenParts).filterNot(keyboard.hiddenWords()::contains) }
        } else readingAwareCandidates(filteredCandidates, buffer, fullReading)
        return NineKeyRecall(
            buffer, syllables, splitRecall, pickedSeg, lexicon, pinyinLookup, explicitFilter, selectedReadings,
            commonIndex, fullReading, ::acceptsReading, finalCandidates,
        )
    }

    private fun publishPage(
        page: NineKeyPageComposer,
        ranked: NineKeyPageRanking.RankedPage,
        fixtureActionNs: Long,
    ) {
        val recall = page.recall
        val words = page.words
        val strip = page.strip
        val buffer = recall.buffer
        fun eligible(words: List<String>) = if (ranked.rejected.isEmpty()) words else words.filterNot { it in ranked.rejected }
        val remaining = if (ranked.operator == null) eligible(words.otherWords) else emptyList()
        val pool = NineKeyPagePublisher.pool(
            lastPublishSignature ?: publishSignature(buffer), ranked.orderedPublished,
            if (ranked.broadPool && ranked.operator == null) HiddenCandidates.filterWords(eligible(words.displayWords)) else null,
            ranked.narrowed || ranked.focusedTail || ranked.operator != null, ranked.useQuality, eligible(words.dpSentences), remaining,
            if (!ranked.hasExactChars && ranked.operator == null) words.emoji else emptyList(),
            if (ranked.operator == null) strip.formatChips else emptyList(), page.hints.literalLabel, ranked.publishedChips)
        expandedRecall.cancel()
        NineKeyPagePublisher.publish(candidatePool, pool, ranked.orderedPublished, page.spelling.shortcuts, ranked.publishedChips,
            if (ranked.operator == null) strip.plan else null, pageCommit(buffer, ranked.added, page.spelling.shortcutWords))
        if (fixtureActionNs != 0L && ranked.orderedPublished.isNotEmpty()) {
            keyboard.noteFixtureCandidateFrame(fixtureActionNs)
        }
        NineKeyPerf.markCandidates()
        // 真机验收：debug 构建里每 32 次发布打一轮 P95 小结，`adb logcat -s NineKeyPerf` 可取。
        NineKeyPerf.notePublish()
        // The strip only fits a handful of chips; the expanded grid is where the user asks for
        // more. Collecting the deep prefix matches costs two table scans, so it is debounced until
        // the user pauses; the expanded window still shows the strip page in the meantime.
        if (!ranked.narrowed && !ranked.focusedTail && ranked.operator == null)
            expandedRecall.scheduleDeepScan(session.pickedInitials, buffer, recall.lexicon, remaining, ranked.orderedPublished, recall.pickedSeg?.syllables)
        // 卡顿整改：这行会把 preedit + 全部候选格式化成字符串，即使没有 logcat 也照样执行，
        // 所以只在 debuggable 构建里保留。
        if (NineKeyPerf.isDebuggable) {
            Timber.d("ninekey publish digits=%d preeditLength=%d candidates=%d", buffer.length,
                page.preedit.preview?.length ?: 0, recall.finalCandidates.size)
        }
    }
}
