/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import androidx.core.view.allViews
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.core.NineKeyPerf
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace
import org.fcitx.fcitx5.android.data.keycustom.KeyLayout
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.data.prefs.CandidateEnhancements
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePool
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.fcitx.fcitx5.android.input.candidates.NineKeySingleDigit
import org.fcitx.fcitx5.android.input.candidates.expanded.window.BaseExpandedCandidateWindow
import org.fcitx.fcitx5.android.input.ninekey.NineKeyDpPrewarmer
import org.fcitx.fcitx5.android.input.ninekey.NineKeySessionRetention
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.preedit.NineKeySyllableEditor
import timber.log.Timber

@SuppressLint("ViewConstructor")
class NineKeySentenceKeyboard(context: Context, theme: Theme) :
    BaseKeyboard(context, theme, Layout, KeyLayout.NINE.modeId), BaseExpandedCandidateWindow.LocalCandidateController {
    companion object {
        const val Name = "NineKeySentence"
        val Layout = NineKeySentenceKeys.Layout
        /**
         * 整句 DP 的预热串。第 0 次 DP 要付 LM provider 首加载 + JIT 的代价（真机实测 20ms，
         * 而暖态 p95 只有 14.5ms）。词表就绪后在后台空跑一次，用户第一次按键就不用再付这笔钱。
         */
        private const val DP_PREWARM_DIGITS = "54684268"
    }

    /** PLAN3 #21: the digit run, testable without a View (see [NineKeySessionBuffer]). */
    private val session = NineKeySessionBuffer()

    /** PLAN3 #24: the last run a backspace or swipe-clear dropped, restorable once. */
    private val undo = NineKeyUndo()

    /** Two-state left column: punctuation by usage, or the current digit run's segmentations. */
    internal val sideColumn: NineKeySideColumn = NineKeySideColumn(
        context,
        theme,
        onPunctuation = { text ->
            // 标点也是已上屏文字的一部分：记成「没有数字码的段」，这样回选到它前面的音节时
            // 它会被一起退回 preedit（否则光标前的文字就和段表对不上，回选只能放弃）。
            commits.rememberCommittedSection("", text)
            onAction(KeyAction.CommitAction(text))
        },
        onOpenSymbols = {
            onAction(KeyAction.LayoutSwitchAction(PickerWindow.Key.Symbol.name))
        },
        onSegmentationSelected = { splits.selectSegmentation(it) },
        onLetterSelected = { letter ->
            val digit = session.digits.singleOrNull()
            if (digit != null && letter in NineKeySingleDigit.lettersFor(digit)) {
                session.selectedLetter = NineKeySideColumnLogic.nextLetterFilter(session.selectedLetter, letter)
                session.pickedInitials = session.selectedLetter?.toString()
                session.pickedReading = null
                publishLocalCandidates()
            }
        },
        onExpand = { onToggleExpand?.invoke() },
        onCollapse = { onToggleExpand?.invoke() },
    )

    private val readings = NineKeyCandidateReadings()
    private val column: NineKeySplitColumn = NineKeySplitColumn(sideColumn, session, readings, ::hiddenWords, ::bindSideReadings)
    internal val commits: NineKeySentenceCommits = NineKeySentenceCommits(this, session, column, readings)
    internal val splits: NineKeySentenceSplits = NineKeySentenceSplits(this, session, column, readings)
    internal val candidates: NineKeySentenceCandidates = NineKeySentenceCandidates(this, session, column, readings)
    internal val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun bindSideReadings(
        buffer: String, parts: List<String>, index: Int, options: List<String>, selected: String?,
    ) = splits.bindSideReadings(buffer, parts, index, options, selected)

    init {
        NineKeyAll.setShardedEnabled(NineKeyPrefs.shardedAll(context))
        splits.bind()
        sideColumn.onCommitAll = commits::commitWholeRun
        sideColumn.setOnLongClickListener { commits.openSyllableReselectMenu() }
    }

    /** Set by [KeyboardWindow] to the shared 26-key candidate expansion implementation. */
    var onToggleExpand: (() -> Unit)? = null
        set(value) {
            field = value?.let { toggle ->
                {
                    // The toggle detaches this keyboard (expanded window) and attaches it again
                    // on collapse; the digit run has to survive that round trip (#3).
                    windowSwitchKeepsSession = true
                    toggle()
                }
            }
        }

    private var windowSwitchKeepsSession = false

    private val sentenceDpPrewarmer = NineKeyDpPrewarmer(this, ::fixtureTimingActive, ::prewarmSentenceDp)

    /**
     * #3: true while this keyboard owns a live composition. The expanded candidate window reads
     * this (together with [NineKeyLocalCandidates.hasLocalChips]) because it outlives the view
     * detach that clears the strip's own snapshot.
     */
    @Volatile
    var isActive: Boolean = false

    private var learningAttachEpoch = 0L
    private var learningSessionEpoch = 0L

    /** Graded backspace: the first repeat after 400 ms deletes a word, after 1.2 s a sentence. */
    private var backspaceRunStartMs = 0L
    private var lastBackspaceAtMs = 0L

    /**
     * P0: the first digits can arrive before [NineKeyLexicon] has finished parsing its tables; the
     * strip then stays empty (the old behaviour showed only the engine candidates, e.g. 57 lost
     * 沮丧/两球). Republish the current run once the tables are ready.
     */
    private val lexiconReadyListener: () -> Unit = {
        // 词表换了，旧的桶计数全部作废：左列的分段徽标（·n / 9+）不能拿上一份词表数出来的数字。
        column.invalidateCounts()
        prewarmSentenceDp()
        if (isAttachedToWindow && !session.isEmpty) {
            Timber.d("ninekey lexicon ready, republish digits=%d", digitBuffer.length)
            candidates.invalidateCandidateMemo()
            candidates.lastPublishSignature = null
            scheduleRefinement()
        }
    }

    private val keys = NineKeySentenceKeys(this, keyRows, theme, sideColumn)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        keys.resize(w)
    }

    internal fun refreshRightColumnKey(composing: Boolean) = keys.refreshRightColumnKey(composing)

    init {
        // #49: the 「简拼」 hint in the left column re-runs the local lookup, whose shorthand
        // fallback (abbrev -> index -> prefix -> phrases) resolves runs without syllables.
        sideColumn.onAbbrevHintClick = { if (digitBuffer.isNotEmpty()) publishLocalCandidates() }
        // P0: start the table load right away instead of waiting for onAttach + a grace period,
        // and listen for completion so a digit typed during the load window still gets its
        // local candidates as soon as the tables are ready.
        NineKeyLexicon.addReadyListener(lexiconReadyListener)
        NineKeyLexicon.prewarm(context)
        Thread {
            readings.loadCharReadings(context)
            // 卡顿整改：简拼表也只在后台预热一次，按键路径只读已加载的表。
            runCatching { PinyinAbbrevIndex.load(context) }
        }.apply {
            name = "nine-key-char-readings"
            isDaemon = true
            start()
        }
    }

    /** Nine-key digits typed since the composition was last cleared (never longer than 96). */
    private val digitBuffer: String get() = session.digits

    internal val pendingEditText: String?
        get() = if (session.isEmpty) null else outputPreeditText()

    internal fun resetAfterEditorCommand() {
        commits.clearHistory()
        session.lastCommittedWord = null
        clearLocalState("editor-command")
    }

    override fun onAction(action: KeyAction, source: KeyActionListener.Source) {
        // The controller must see the raw digits before a switch. Opening or cancelling
        // the picker and selecting a disabled or already active mode leave them intact.
        when (action) {
            is KeyAction.ToolAction, KeyAction.HandwritingAction, KeyAction.ShowInputMethodPickerAction,
            KeyAction.LangSwitchShortAction, KeyAction.LangSwitchLongAction, KeyAction.LangSwitchAction -> {
                super.onAction(action, source)
                return
            }
            else -> Unit
        }
        // A commit can arrive before Choreographer has shown the last digit.
        if (digitPublishScheduled && (action is KeyAction.ToggleExpandAction ||
                action is KeyAction.CommitAction || (action is KeyAction.SymAction &&
                    (action.sym.sym == FcitxKeyMapping.FcitxKey_space ||
                        action.sym.sym == FcitxKeyMapping.FcitxKey_Return)))) {
            publishLocalCandidates()
        }
        if (action is KeyAction.FcitxKeyAction && (action.act == "," || action.act == ".")) {
            val mark = if (action.act == ",") "，" else "。"
            onAction(KeyAction.CommitAction(mark), source)
            return
        }
        if (action is KeyAction.ClearPreeditAction) {
            if (digitBuffer.isNotEmpty() || imeService()?.appliedHostComposition().isNullOrEmpty() == false) {
                clearPreeditOnly()
            } else {
                super.onAction(KeyAction.PickerSwitchAction(PickerWindow.Key.Emoji), source)
            }
            return
        }
        if (action is KeyAction.ToggleExpandAction) {
            // 和候选条右端箭头同一入口，不提交 preedit、不清空 digit run、不动光标。
            onToggleExpand?.invoke()
            return
        }
        val backspace = action is KeyAction.SymAction && action.sym.sym == FcitxKeyMapping.FcitxKey_BackSpace
        if (!backspace) undo.clear()
        if (action is KeyAction.NineKeyAction) sentenceDpPrewarmer.cancelPending()
        // PLAN3 #13: a digit in direct mode becomes literal text, never an engine composition.
        if (action is KeyAction.NineKeyAction && NineKeyPrefs.directDigits(context)) {
            session.clear()
            super.onAction(KeyAction.LocalCandidateAction(action.key.toString()), source)
            return
        }
        // 未点候选直接按输出/回车：把当前拼音原样上屏。九键的数字串本身不是文字，这里优先取
        // 宿主 composing（用户看到的字母），没有时退回当前切分的 preedit / 简拼串，再退数字。
        if (action is KeyAction.SymAction &&
            action.sym.sym == FcitxKeyMapping.FcitxKey_Return &&
            !session.isEmpty
        ) {
            // 用户反馈（r12 ②）：输出键必须 commit 当前 preedit 原文，再触发编辑器动作。
            // - 引擎已有 composing（host）：直接放行 Return，由引擎 commit 一次 preedit 再
            //   触发 performEditorAction，避免我们和引擎各 commit 一次。
            // - 本地预览模式（引擎 composing 为空）：本地 CommitAction 上屏原文后再放行
            //   Return 触发编辑器动作。
            val host = imeService()?.appliedHostComposition()?.trim().orEmpty()
            val raw = outputPreeditText()
            clearLocalState("raw-return")
            Timber.d("ninekey output commit preedit=%s", raw)
            if (host.isEmpty() && raw.isNotEmpty()) {
                super.onAction(KeyAction.CommitAction(raw), source)
            }
            super.onAction(action, source)
            return
        }
        // hhh: with no full-syllable segmentation the engine would commit "h h h". Commit the
        // compact initials (and drop the run) instead, matching what the candidates strip shows.
        if (action is KeyAction.SymAction &&
            action.sym.sym == FcitxKeyMapping.FcitxKey_space &&
            !session.isEmpty && column.segmentations.isEmpty()
        ) {
            val compact = fallbackInitials(digitBuffer).replace(" ", "")
            if (compact.isNotEmpty()) {
                clearLocalState("compact-commit")
                super.onAction(KeyAction.LocalCandidateAction(compact), source)
                return
            }
        }
        val now = SystemClock.uptimeMillis()
        when {
            action is KeyAction.NineKeyAction -> {
                session.appendKeepingPrefix(action.key)
                column.selected = 0
            }
            backspace -> {
                // 用户反馈 ⑤：有音节高亮时 ⌫ = 退出编辑态，不删音节、不动 preedit。
                if (NineKeySyllableEditor.activeIndex >= 0) {
                    Timber.d(
                        "ninekey syllable edit cleared by backspace index=%d",
                        NineKeySyllableEditor.activeIndex
                    )
                    NineKeySyllableEditor.clear()
                    return
                }
                if (!session.isEmpty) {
                    deleteLastDigit()
                    return
                } else {
                    // 退格要动已经上屏的文字了：回选历史立刻作废，否则长按会按一张过期的
                    // 段表去删字（删错用户已经改好的内容）。
                    commits.clearHistory()
                    val restored = undo.take(now)
                    if (restored != null) {
                        session.mirror(restored)
                        session.pickedSegmentation = null
                        publishLocalCandidates()
                        // The backspace was consumed by the undo; the engine must not also delete
                        // text behind the restored digit run.
                        return
                    }
                    // Graded long-press: 0-400 ms deletes a character (engine path below),
                    // 400-1200 ms a word, and beyond that a sentence.
                    if (now - lastBackspaceAtMs > 700) backspaceRunStartMs = now
                    lastBackspaceAtMs = now
                    val held = now - backspaceRunStartMs
                    if (held >= 1200) {
                        if (imeService()?.deleteSentenceBeforeCursor() == true) return
                    } else if (held >= 400) {
                        if (imeService()?.deleteWordBeforeCursor() == true) return
                    }
                }
            }
            action is KeyAction.ClearAllTextAction -> {
                // #5: long-press backspace clears the digit run immediately. Forwarding this to
                // the shared handler would open the editor's "全部删除" dialog, so the keyboard
                // consumes it here and only cancels the engine's composition.
                session.clear()
                session.pickedSegmentation = null
                column.selected = 0
                // 全部删除：已上屏的文字要被整体清掉，回选历史一起丢。
                commits.clearHistory()
                imeService()?.postFcitxJob {
                    sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                }
                publishLocalCandidates()
                return
            }
            else -> {
                session.clear()
                session.pickedSegmentation = null
            }
        }
        val commitLike = action is KeyAction.LocalCandidateAction ||
            action is KeyAction.CommitAction ||
            (action is KeyAction.SymAction &&
                (action.sym.sym == FcitxKeyMapping.FcitxKey_space ||
                    action.sym.sym == FcitxKeyMapping.FcitxKey_Return))
        super.onAction(action, source)
        // I 段：引擎候选/空格/回车也走同一段 input→commit 计时；markCommit 自身幂等。
        if (commitLike) NineKeyPerf.markCommit()
        // 快速连按：一次按键就要重算取词/切分/侧栏，连打时前面几帧的中间结果用户根本看不到，
        // 却把主线程塞满、后面按键排队（体感就是“越按越卡”）。数字键改为合并到下一帧只发布
        // 最新状态；提交/翻页/删除仍同步发布，保证上屏和候选条立刻一致。
        if (action is KeyAction.NineKeyAction) scheduleDigitPublish() else publishLocalCandidates()
    }

    // UI-thread completions (index, sentence plan, scorer, learning) may arrive together.
    // A foreground tap or commit always wins over a pending refinement.
    private var refining = false
    internal fun scheduleRefinement() {
        if (!isAttachedToWindow || digitBuffer.isEmpty() || digitPublishScheduled) return
        refining = true
        digitPublishScheduled = true
        postOnAnimation(publishDigits)
    }

    private var digitPublishScheduled = false
    private var fixtureDigitActionNs = 0L
    private var fixtureFrameId = 0

    internal fun fixtureTimingActive(): Boolean =
        org.fcitx.fcitx5.android.BuildConfig.DEBUG && FixtureTimingTrace.isEnabled() &&
            imeService()?.currentInputEditorInfo?.packageName == "org.fcitx.v058fixture"

    private fun scheduleDigitPublish() {
        if (fixtureTimingActive()) fixtureDigitActionNs = System.nanoTime()
        if (refining) cancelDigitPublish()
        if (digitPublishScheduled) return
        digitPublishScheduled = true
        // The strip already coalesces its own frame. Publish the first digit
        // on the next loop turn so a fresh row need not wait through two vsyncs.
        if (digitBuffer.length == 1) post(publishDigits) else postOnAnimation(publishDigits)
    }

    private val publishDigits = Runnable {
        refining = false
        digitPublishScheduled = false
        val actionNs = fixtureDigitActionNs
        fixtureDigitActionNs = 0L
        if (isAttachedToWindow) publishLocalCandidates(actionNs)
    }

    private fun cancelDigitPublish() {
        if (!digitPublishScheduled) return
        removeCallbacks(publishDigits)
        refining = false
        digitPublishScheduled = false
        fixtureDigitActionNs = 0L
    }

    /**
     * 二.1: 设置项 `candidate_enhancements/context_scoring`（默认开）。与 26 键共用同一个 pref
     * 文件与键，避免两套键盘的开关行为不一致。
     */
    private fun readContextScoringPref(): Boolean = runCatching {
        val prefs = context.getSharedPreferences(CandidateEnhancements.PREF_FILE, Context.MODE_PRIVATE)
        CandidateEnhancements.contextScoringEnabled(
            prefs.getBoolean(CandidateEnhancements.PREF_CONTEXT_SCORING, true)
        )
    }.getOrDefault(true)

    /** 输出键要上屏的原文：宿主 composing → 本地预览 preedit → 分词 preedit。 */
    private fun outputPreeditText(): String {
        imeService()?.appliedHostComposition()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        NineKeyLocalCandidates.preedit()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return rawPinyinText().trim()
    }

    private fun rawPinyinText(): String {
        // `InputConnection` has no composing-text getter; the keyboard's own split is the source of
        // truth here (it is exactly what the strip shows), with shorthand/digits as fallbacks.
        val chosen = session.pickedSegmentation ?: column.current
        val preedit = chosen?.preedit?.replace(" ", "")?.lowercase().orEmpty()
        if (preedit.isNotEmpty()) return preedit
        val initials = fallbackInitials(digitBuffer).replace(" ", "")
        return initials.ifEmpty { digitBuffer }
    }

    /**
     * Deletes one digit of the current nine-key run and republishes the local candidates.
     *
     * Exposed for the expanded candidate window: while expanded that window owns the Backspace
     * key, but the digit run lives in this keyboard's session. Returns false when the run is
     * already empty, so the caller can forward the Backspace to the engine (the engine then
     * deletes a real character or its own composition).
     */
    override fun deleteLastDigit(): Boolean {
        if (session.isEmpty) return false
        val before = digitBuffer
        session.backspace()
        column.selected = 0
        session.resetSelection(session.sideReading?.afterBackspace(session.digits))
        candidates.invalidateCandidateMemo()
        // Same undo arm as the keyboard Backspace: the last digit of a run is recoverable once.
        if (session.isEmpty) undo.rememberDeletion(before, SystemClock.uptimeMillis())
        publishLocalCandidates(forceSideColumn = true)
        return true
    }

    /**
     * Commits the local candidate at [index] of the expanded list
     * ([NineKeyLocalCandidates.expandedTexts]). Exposed for the expanded candidate window so its
     * taps go through the keyboard's normal local-commit path (undo chip included) instead of an
     * adapter callback that only understands the strip's negative indices.
     */
    fun selectLocal(index: Int): Boolean = NineKeyLocalCandidates.commitAt(index)

    /** Text variant of [selectLocal] for callers that hold the chip label rather than its index. */
    override fun selectLocal(text: String): Boolean = NineKeyLocalCandidates.commit(text)

    /** 忘记词汇后由候选栏调用，让本地候选立刻按新的隐藏表重算一次。 */
    fun refreshLocalCandidates() {
        hiddenCache = null
        // 隐藏表变了，候选记忆的键里虽然带了 hiddenWords 的身份哈希，但这里显式作废更稳。
        candidates.invalidateCandidateMemo()
        if (digitBuffer.isNotEmpty()) publishLocalCandidates()
    }

    private var hiddenCache: Set<String>? = null

    private var cachedFilterEnabled = false

    private var cachedSuggestEmoji = true

    internal fun hiddenWords(): Set<String> {
        val enabled = HiddenCandidates.filteringEnabled
        val suggest = HiddenCandidates.suggestEmoji
        if (enabled == cachedFilterEnabled && suggest == cachedSuggestEmoji) hiddenCache?.let { return it }
        cachedSuggestEmoji = suggest
        cachedFilterEnabled = enabled
        return runCatching { HiddenCandidates.excluded() }
            .getOrElse { emptySet<String>() }
            .also { hiddenCache = it }
    }

    private fun prewarmSentenceDp() {
        if (!isAttachedToWindow || !session.isEmpty || !NineKeyPrefs.dpSentences(context)) return
        val snapshot = NineKeyLexicon.current() ?: return
        sentenceDpPrewarmer.request(snapshot, fixtureTimingActive()) {
            NineKeySentenceDecoder.computeDpSentences(DP_PREWARM_DIGITS, snapshot, null)
        }
    }

    /**
     * B：九键唯一候选池。条与展开窗都从这里取（`words` 与 `emoji` 已分开），不再各自拍一份
     * 临时列表。必须在主线程调用：内部会触发一次 publish（重算/复用由 stamp 决定）。
     */
    internal suspend fun buildPool(): NineKeyCandidatePool {
        publishLocalCandidates()
        return candidates.candidatePool.pool ?: NineKeyCandidatePool(stamp(), emptyList())
    }

    internal fun stamp(): String = candidates.stamp()

    internal fun publishLocalCandidates(fixtureActionNs: Long = 0L, forceSideColumn: Boolean = false) {
        cancelDigitPublish()
        candidates.publish(fixtureActionNs, forceSideColumn)
    }

    internal fun noteFixtureCandidateFrame(actionNs: Long) {
        if (!fixtureTimingActive()) return
        val id = ++fixtureFrameId
        val publicationUs = (System.nanoTime() - actionNs) / 1_000
        FixtureTimingTrace.log("G63Frame", "id=$id publicationUs=$publicationUs")
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q || !isHardwareAccelerated) return
        val observer = viewTreeObserver
        if (!observer.isAlive) return
        observer.registerFrameCommitCallback {
            if (id != fixtureFrameId || !fixtureTimingActive()) return@registerFrameCommitCallback
            val submissionUs = (System.nanoTime() - actionNs) / 1_000
            FixtureTimingTrace.log("G63Frame", "id=$id submissionUs=$submissionUs")
        }
    }

    internal fun currentLearningSession(): Long? {
        val ime = imeService() ?: return null
        if (ime.currentInputConnection == null ||
            !org.fcitx.fcitx5.android.input.PasswordFieldPolicy.allowsLearning(ime.currentInputEditorInfo)
        ) return null
        return ime.inputSessionId
    }

    internal fun commitAction(action: KeyAction) = onAction(action)

    internal fun dispatchLocalCandidate(text: String, remaining: String) {
        // Expanded candidates detach the key listener. A segment with a live listener must
        // bypass onAction so ordinary commit handling cannot clear its unconsumed digits.
        when {
            keyActionListener == null -> imeService()?.commitLocalCandidate(text)
            remaining.isNotEmpty() -> super.onAction(
                KeyAction.LocalCandidateAction(text, remaining), KeyActionListener.Source.Keyboard
            )
            else -> onAction(KeyAction.LocalCandidateAction(text))
        }
    }

    internal fun imeService(): FcitxInputMethodService? {
        var ctx: android.content.Context? = context
        repeat(12) {
            if (ctx is FcitxInputMethodService) return ctx
            ctx = (ctx as? android.content.ContextWrapper)?.baseContext ?: return null
        }
        return null
    }

    /**
     * Drop the digit run. Every path that ends or invalidates a composition goes through here,
     * so nothing can outlive its buffer.
     */
    internal fun clearLocalState(reason: String = "unknown") {
        cancelDigitPublish()
        candidates.resetAdaptive()
        column.clearPrefix()
        splits.cancelExactReading()
        Timber.d("ninekey clear digits=%d reason=%s", digitBuffer.length, reason)
        session.resetSelection()
        isActive = false
        candidates.formatCommit.clear()
        session.clear()
        // Local T9 may never receive an empty host preedit after the last syllable.
        refreshRightColumnKey(composing = false)
        undo.clear()
        column.clearRows()
        sideColumn.showIdle()
        NineKeyLocalCandidates.clear()
        candidates.clearRun()
        // 用户反馈 ⑤：会话清空后不能再挂着某个音节的编辑态，否则下一次输入会错高亮。
        NineKeySyllableEditor.clear()
    }

    /**
     * 用户反馈 r19：切到 26 键时必须把九键本地会话一次性清空 —— 本地 preedit 不经过引擎，
     * 键盘类型切换不会自动收尾，条带与候选会以 26 键的壳继续显示九键内容。
     */
    internal fun clearLocalSessionOnSwitch(target: String) {
        clearLocalState("layout-switch")
        Timber.d("ninekey session cleared on layout switch -> %s", target)
    }

    /** Capture the actual keys, including a digit still waiting for the next strip frame. */
    internal fun pendingDigits(): String = digitBuffer

    /** The caller checks editor and layout ownership before restoring a nine-key draft. */
    internal fun restoreDigits(digits: String): Boolean {
        if (!isAttachedToWindow || NineKeyPrefs.directDigits(context) ||
            digits.length !in 1..NineKeyCandidateRules.MAX_DIGITS || digits.any { it !in '2'..'9' }
        ) return false
        // Even an identical run may have a user-selected reading. Do not reset its selection.
        if (!session.isEmpty) return digitBuffer == digits
        session.replaceDigits(digits)
        column.selected = 0
        session.resetSelection()
        publishLocalCandidates()
        return true
    }

    /**
     * Keep the local digit run in step with the engine preedit.
     *
     * Nine-key preedit is “selected hanzi + remaining digits”. Once the selected part appears, a
     * list derived from the whole digit run no longer matches what the user can still choose
     * (the classic “pinyin and words do not correspond” report), so only the digits after the
     * last committed hanzi are kept. A pure digit run is mirrored verbatim.
     */
    override fun onPreeditUpdate(text: CharSequence) {
        // 用户反馈 ②③：九键本地音节串阶段引擎 preedit 是空的，只按引擎 text 判断会把两态
        // 一直画成「空闲」；图标两态统一由本地 digit 缓冲驱动。
        refreshRightColumnKey(composing = digitBuffer.isNotEmpty())
        if (text.isEmpty()) return
        val lastHan = text.indexOfLast { it.code in 0x4E00..0x9FFF }
        val digits = NineKeyPreeditMirror.remainingDigits(text)
        if (digits == digitBuffer) return
        // A stale engine composition must never grow the run: the user typed this buffer, and
        // adopting a longer digit string produced four-syllable words for a two-syllable input
        // ("buneng" resolving 不能自已 while 不能 was missing entirely).
        if (digits.length > digitBuffer.length) {
            Timber.w("ninekey ignore-longer-engine-run ours=%d engine=%d", digitBuffer.length, digits.length)
            return
        }
        if (digits.isEmpty()) {
            if (lastHan >= 0) clearLocalState("engine-selection")
            return
        }
        session.mirror(digits.takeLast(NineKeyCandidateRules.MAX_DIGITS))
        column.selected = 0
        session.pickedSegmentation = null
        session.pickedInitials = null
        session.pickedReading = null
        publishLocalCandidates()
    }

    private fun onEditingSyllableTapped(index: Int) {
        Timber.d("ninekey syllable edit select index=%d", index)
        // 左栏换成「被选中音节」的候选：强制刷新，绕过 publishLocalCandidates 的签名短路。
        publishLocalCandidates(forceSideColumn = true)
    }

    /** 输入态右列第 2 行：只清当前输入（不 commit、不退出输入法、不动正文）。 */
    private fun clearPreeditOnly() {
        clearLocalState("right-column-clear")
        imeService()?.postFcitxJob {
            sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
        }
    }

    override fun onCompositionCleared() {
        refreshRightColumnKey(composing = false)
        super.onCompositionCleared()
    }

    override fun onAttach() {
        hiddenCache = null
        // 26 键的组合打分一直在吃 LmCache 的「上一个上屏词 → 候选」提交对加成，九键此前只有
        // bigram 模型。这里把同一份缓存接进九键的上下文重排，两套键盘对同一段使用习惯给出
        // 同方向的信号（缓存未观察过时返回 0，顺序与旧版逐字节一致）。
        NineKeyRanking.installPairBonus { prev, word ->
            org.fcitx.fcitx5.android.data.lm.LmCache.cache.bonus(prev, word)
        }
        // An expanded candidate window keeps this run. A keyboard switch clears it explicitly,
        // and the controller may later restore the saved digits for this layout.
        if (NineKeySessionRetention.clearsSession(
                NineKeySessionRetention.Event.WindowAttach, windowSwitchKeepsSession
            )
        ) {
            clearLocalState("attach")
            session.lastCommittedWord = null
        }
        val returningFromWindow = windowSwitchKeepsSession
        windowSwitchKeepsSession = false
        // I 段：attach 只安装一次；StrictMode 探针仅在 debuggable 构建生效。
        NineKeyPerf.attach(context)
        NineKeyLocalCandidates.onForgotten = { refreshLocalCandidates() }
        NineKeySyllableEditor.install({ index -> onEditingSyllableTapped(index) }, cleared = {
            // 用户反馈 ⑤：取消高亮后左栏回到「末音节候选」。
            if (isAttachedToWindow) publishLocalCandidates(forceSideColumn = true)
        })
        // P0: the initial load already started in [init]; re-register here because detach removes
        // the listener, and re-request the load in case an earlier attempt was cancelled.
        NineKeyLexicon.addReadyListener(lexiconReadyListener)
        NineKeyLexicon.prewarm(context)
        // Both persistent learning stores load on the ranker worker. Until then the existing
        // non-learning candidates remain available without blocking the input thread.
        val attachEpoch = ++learningAttachEpoch
        val sessionEpoch = learningSessionEpoch
        runCatching { UserCandidateRanker.get(context) }.getOrNull()?.preloadForNineKey {
            mainHandler.post {
                if (attachEpoch != learningAttachEpoch || !isAttachedToWindow) return@post
                candidates.invalidateRanking()
                if (sessionEpoch == learningSessionEpoch && digitBuffer.isNotEmpty()) {
                    scheduleRefinement()
                }
            }
        }
        // 二.1: 开关读一次 + 后台加载上下文打分器；关掉时这里什么都不做。
        candidates.attach(readContextScoringPref())
        super.onAttach()
        if (digitBuffer.isNotEmpty()) isActive = true
        // G239: a detach (expanded window / window switch) kept the run; republish so the left
        // column and the strip come back without waiting for the next key.
        if (digitBuffer.isNotEmpty()) publishLocalCandidates()
        // L3: closing the expanded window returns focus to the split column when a run is live.
        if (returningFromWindow && digitBuffer.isNotEmpty()) {
            post { if (isAttachedToWindow) sideColumn.requestFocusForSegments() }
        }
    }

    override fun onDetach() {
        candidates.detach()
        column.clearPrefix()
        learningAttachEpoch++
        NineKeyLexicon.removeReadyListener(lexiconReadyListener)
        // 卡顿整改：展开窗就是在这里打开的，把被去抖掉的深前缀预取同步补一次。这条路径一次
        // 会话只走几次（不是连打热路径），换来的是下拉一打开就有深度候选。
        candidates.expandedRecall.flush()
        // Opening expanded candidates detaches the keyboard too. Keep its run, undo stack
        // and prediction page here. A layout change clears the old session separately.
        windowSwitchKeepsSession = true
        NineKeyLocalCandidates.onForgotten = null
        NineKeySyllableEditor.uninstall()
        // r11 ②：本地重建的 override 串跨会话不能留，卸下键盘即作废。
        session.localSyllableOverride = null
        candidates.resetContextScoring()
        super.onDetach()
    }

    override fun onDetachedFromWindow() {
        cancelDigitPublish()
        learningAttachEpoch++
        NineKeyLexicon.removeReadyListener(lexiconReadyListener)
        // 视图真的销毁时丢掉还没跑的深前缀预取（[onDetach] 已经 flush 过一份）。
        candidates.expandedRecall.cancel()
        // Same reason as [onDetach]: the expanded window detaches this view, so the run and its
        // published candidates must survive until a real boundary drops them.
        windowSwitchKeepsSession = true
        candidates.resetContextScoring()
        super.onDetachedFromWindow()
    }

    /**
     * A new editor is a hard boundary. The engine briefly reports an empty preedit right after
     * a digit (before the next preedit update), so [onCompositionCleared] must not drop the
     * digit run: that is the moment the user is about to pick a word from the strip.
     */
    override fun onInputSessionStarted() {
        learningSessionEpoch++
        // G4/H232/H247: new editor is the only hard session boundary. Drop buffer + undo stack
        // here; detach/attach and expand/collapse must not reach this path.
        clearLocalState("new-session")
        // 新编辑器是硬边界：回选历史属于上一个输入框，光标前不再是被记下的那些字。
        commits.clearHistory()
        session.lastCommittedWord = null
        super.onInputSessionStarted()
    }

    override fun onInputMethodUpdate(ime: InputMethodEntry) {
        // A late engine notification must not clear digits restored by the mode controller.
        refreshKeyLabels()
    }

    internal fun refreshKeyLabels() {
        findViewById<TextKeyView>(R.id.button_space)?.mainText?.text = "拼音"
        updateBottomMarks()
    }

    private fun updateBottomMarks() {
        keyRows.lastOrNull()?.allViews?.filterIsInstance<TextKeyView>()?.forEach { view ->
            val mark = (view.def as? KeyDef.Appearance.Text)?.displayText
            if (mark == "," || mark == ".") {
                view.mainText.text = if (mark == ",") "，" else "。"
            }
        }
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) {
        allViews.filterIsInstance<TextKeyView>().forEach { key ->
            val label = (key.def as KeyDef.Appearance.Text).displayText
            if (label.isNotEmpty() && !label.first().isLetter() && !label.first().isWhitespace())
                key.mainText.text = mapping.getOrDefault(label, label)
        }
        updateBottomMarks()
    }

    override fun onReturnDrawableUpdate(returnDrawable: Int) {
        // 用户反馈 ③：输入态输出键固定蓝←，宿主/引擎回传的搜索图标不能把它盖回去。
        if (digitBuffer.isNotEmpty() ||
            imeService()?.appliedHostComposition().isNullOrEmpty() == false
        ) {
            Timber.d("ninekey return drawable kept for composing, ignored=%d", returnDrawable)
            return
        }
        // M-24：仅在空闲态记住宿主动作（搜索/下一项/完成/发送/回车）；输入态忽略，
        // 防止 preedit 非空时宿主下发的默认回车图标覆盖掉动作身份。
        keys.updateReturnDrawable(returnDrawable)
    }
}
