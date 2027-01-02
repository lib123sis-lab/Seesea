/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodSubtype
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.SubtypeManager
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedOffer
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedSuggestions
import org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation
import org.fcitx.fcitx5.android.input.candidates.EnglishHabitContext
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.UnitConversionSuggestions
import org.fcitx.fcitx5.android.input.candidates.sentence.VerifiedSentencePrefix
import org.fcitx.fcitx5.android.input.cursor.CursorRange
import org.fcitx.fcitx5.android.input.cursor.CursorTracker
import org.fcitx.fcitx5.android.input.modes.KeyboardSelectionIntent
import org.fcitx.fcitx5.android.input.modes.KeyboardSessionPolicy
import org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.preedit.PreeditTrace
import org.fcitx.fcitx5.android.utils.DraftRecoveryStore
import org.fcitx.fcitx5.android.utils.forceShowSelf
import org.fcitx.fcitx5.android.utils.monitorCursorAnchor
import timber.log.Timber

class FcitxInputMethodService : LifecycleInputMethodService() {

    internal lateinit var fcitx: FcitxConnection
        private set

    internal val keyboardModes by lazy { KeyboardModeStore.of(this) }
    @Volatile
    internal var languagePolicy = KeyboardSessionPolicy()
        private set

    internal val keyboardIntent = KeyboardSelectionIntent()

    internal fun refreshLanguagePolicy(info: EditorInfo?) {
        languagePolicy = runCatching {
            val snapshot = keyboardModes.snapshot()
            val policy = KeyboardSessionPolicy.from(snapshot, PasswordFieldPolicy.isPassword(info), info?.imeOptions ?: 0)
            if (policy.asciiOnly) policy
            else policy.copy(selected = keyboardIntent.resolve(policy.selected, snapshot.enabledIds))
        }.getOrElse { KeyboardSessionPolicy(asciiOnly = PasswordFieldPolicy.isPassword(info)) }
    }

    /** A direct alphabet may need keyboard-us before its selection has been persisted. */
    internal fun expectKeyboard(mode: KeyboardMode) {
        if (!languagePolicy.asciiOnly) languagePolicy = languagePolicy.copy(selected = mode)
    }

    /** Actual Fcitx IM identity, not the editor locale or a cached user choice. */
    @Volatile private var englishKeyboardActive = false
    internal fun isEnglishKeyboardActive(): Boolean = englishKeyboardActive

    fun updateEnglishKeyboardActive(active: Boolean) {
        englishKeyboardActive = active
    }

    private val engine = ImeEngine(this)

    private val hardwareKeys = HardwareKeyForwarder(this)
    internal lateinit var pkgNameCache: PackageNameCache
        private set

    internal val imeWindow: ImeWindow = ImeWindow(this, ::endTranslation) { sessionLifecycle.reevaluate() }
    internal val inputView: InputView? get() = imeWindow.inputView
    private val candidatesView get() = imeWindow.candidatesView
    internal val inputDeviceMgr: InputDeviceManager get() = imeWindow.inputDeviceMgr
    internal var capabilityFlags
        get() = imeWindow.capabilityFlags
        private set(value) { imeWindow.capabilityFlags = value }

    internal val selection = CursorTracker()
    internal val translator: org.fcitx.fcitx5.android.input.translation.TranslationPanel? get() = outputs.translator
    internal val hostComposition = EditorComposition(this, selection, { editorActive }, { inputDeviceMgr.isVirtualKeyboard })
    internal val undo = EditorUndo(this, hostComposition) { translator != null }
    private val outputs by lazy(LazyThreadSafetyMode.NONE) {
        EditorOutputSession(this, selection, hostComposition, undo, revisions, engineEvents.englishPrefix,
            { inputView }, ::hostConnection, ::routeDraft)
    }

    internal fun startVoiceOutput() = outputs.startVoiceOutput()
    internal fun releaseVoiceOutput(output: LiveEditorOutput) = outputs.releaseVoiceOutput(output)
    internal fun toggleTranslation() = outputs.toggleTranslation()
    internal fun translateClipboardText(text: String) = outputs.translateClipboardText(text)
    internal fun showTranslationPreedit(text: CharSequence) = outputs.showTranslationPreedit(text)
    internal fun startTranslationVoice() = outputs.startTranslationVoice()
    internal fun resizeTranslation() = outputs.resizeTranslation()
    internal fun syncDraftSelection(position: Int) = outputs.syncDraftSelection(position)
    internal fun resetDraft() = outputs.resetDraft()
    private fun endTranslation() = outputs.endTranslation()

    val currentInputSelection: CursorRange
        get() = selection.latest

    /** Last composition applied by this service, available only while its composing range is live. */
    internal fun appliedHostComposition(): String? =
        if (currentInputConnection != null && hostComposition.composing.isNotEmpty()) hostComposition.composingText.toString() else null

    private val edits = KeyboardEdits(this)
    internal fun canCommitVerifiedSentencePrefix(prefix: VerifiedSentencePrefix) = edits.canCommitVerifiedSentencePrefix(prefix)
    internal fun commitVerifiedSentencePrefix(prefix: VerifiedSentencePrefix) = edits.commitVerifiedSentencePrefix(prefix)

    /**
     * 每次用户按下键盘键都会自增。
     *
     * 提交后排队的一次性动作（Escape/reset/剩余码重送）只在「还没有新按键」时才允许执行：
     * 否则它们会插到用户新按的字母前面，把刚打的 `z` 一并取消（表现为「按 z 丢失」「自动空格」）。
     */
    internal val keyDispatchEpoch get() = revisions.key

    internal val searchKeys = SearchKeyDispatch(this) { selection.latest.start }

    /**
     * 键盘按键进入引擎之前调用：立刻解除提交回显守卫，并推进输入代际。
     *
     * 守卫原本只在「收到不同的 preedit」时才解除，提交后再打同一串拼音（例如提交「好」后又打
     * `hao`）会被误判成迟到的回显，候选条随之整条消失——用户看到的就是「有时不显示候选词」。
     */
    internal fun draftComposing(): Boolean =
        hostComposition.composing.isNotEmpty() || PreeditLifecycle.isComposing || NineKeyLocalCandidates.preedit() != null

    internal fun noteKeyDispatched(
        invalidateArithmetic: Boolean = true,
        backspaceDown: Boolean = false,
        stationaryUp: Boolean = false
    ): Boolean {
        translator?.onKeyboardInput()
        if (invalidateArithmetic) ArithmeticCommittedSuggestions.inputDispatched()
        val tapRelease = revisions.keyDispatched(backspaceDown, stationaryUp)
        hostComposition.commitPreeditGuard.clear()
        // 候选栏的 preedit 条走 PreeditLifecycle 自己的回显窗口：只清服务层守卫不够，
        // 用户提交后马上重打同一串拼音时，条上的预览会被 UI 侧的门继续吞掉（预览拼音消失）。
        // 真实按键一到就解除两处守卫，窗口只兜「没有任何按键」的异常回显。
        PreeditLifecycle.clearEcho()
        return tapRelease
    }

    init {
        PreeditTrace.enabled = BuildConfig.DEBUG
    }

    /** Full-keyboard ranking key. A final frame after disconnection falls back to unranked. */
    val currentPreeditCode: String
        get() = runCatching {
            fcitx.runImmediately {
                hostComposition.composingText.toString().replace(" ", "").ifEmpty {
                    clientPreeditCached.toString().replace(" ", "").ifEmpty {
                        inputPanelCached.preedit.toString().replace(" ", "")
                    }
                }
            }
        }.getOrElse { "" }

    val directEditGeneration: Long get() = revisions.movement

    private val prefs = AppPrefs.getInstance()
    // Inline suggestions are fixed. Leave the legacy preference untouched for downgrades.
    private val ignoreSystemCursor by prefs.advanced.ignoreSystemCursor

    fun postFcitxJob(block: suspend FcitxAPI.() -> Unit) = engine.postFcitxJob(block)
    suspend fun awaitFcitxJob(block: suspend FcitxAPI.() -> Unit) = engine.awaitFcitxJob(block)
    internal val fullPinyinActive get() = inputView?.fullPinyinActive == true
    internal fun waitingForSpelling() = engine.waitingForSpelling()
    internal fun trackBackspace(owner: Long, editor: InputConnection, job: Job) = engine.trackBackspace(owner, editor, job)
    internal fun eraseUnsentLetter() = engine.eraseUnsentLetter()
    internal fun showPendingEnglishBeforeSwitch() = engineEvents.showPendingEnglishBeforeSwitch()
    internal fun postLetter(key: FcitxAPI.VirtualLetter, editor: InputConnection) = engine.postLetter(key, editor)
    private val sessionLifecycle: InputSessionLifecycle by lazy(LazyThreadSafetyMode.NONE) {
        InputSessionLifecycle(lifecycleScope,
            physicalConnection = { !inputDeviceMgr.isVirtualKeyboard && currentInputConnection != null },
            clipboard = { ClipboardManager.setInputActive(it, currentInputEditorInfo != null && !PasswordFieldPolicy.isPassword(currentInputEditorInfo)) },
            timeoutMs = { AdaptiveInputPolicy.idleDelayMs },
            release = ::releaseIdleSession)
    }
    private val inputIdle get() = sessionLifecycle.idle
    internal val isInputIdle get() = inputIdle
    internal fun activateInput() = sessionLifecycle.activate()
    internal val editorActive get() = sessionLifecycle.active
    internal val serviceDestroyed get() = sessionLifecycle.destroyed
    internal val revisions = EditorRevisions()
    internal val editorSession get() = revisions.session
    val inputSessionId: Long get() = editorSession
    private val clearEditor = ClearEditorConfirmation(this, selection)
    private val voiceNotification = VoiceCaptureNotification(this)

    // Clients can leave on a worker thread; IME state and Job ownership stay on Main.
    private val onEngineClientsChanged: () -> Unit = {
        lifecycleScope.launch { sessionLifecycle.reevaluate() }
        Unit
    }

    private suspend fun releaseIdleSession(stillIdle: () -> Boolean) {
        try {
            Timber.d("Idle release requested")
            org.fcitx.fcitx5.android.core.runtime.ModelResidency.editorIdle(AdaptiveInputPolicy.canPrewarm)
            trimmer.releaseIdle()
            FcitxDaemon.pauseIfOnlyClient(javaClass.name, stillIdle)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Idle release skipped")
        }
    }

    fun confirmClearEditor(dialogContext: Context, originalStart: Int = -1, originalEnd: Int = -1) =
        clearEditor.show(dialogContext, originalStart, originalEnd, translator)

    private val editorSelection: EditorSelection = EditorSelection(this, hostComposition, undo, revisions,
        translator = { translator }, ignoreSystemCursor = { ignoreSystemCursor })

    internal suspend fun clearBoundEditor(ic: InputConnection, current: () -> Boolean) =
        editorSelection.clearBoundEditor(ic, current)
    internal fun finishBoundComposition(ic: InputConnection, local: String?) = editorSelection.finishBoundComposition(ic, local)
    internal fun performBoundAction(ic: InputConnection, action: Int) = editorSelection.performBoundAction(ic, action)
    internal fun selectAllBoundText(ic: InputConnection) = editorSelection.selectAllBoundText(ic)
    internal fun pasteBoundText(ic: InputConnection, text: String?) = editorSelection.pasteBoundText(ic, text)

    fun beginVoiceCaptureForeground() = voiceNotification.beginVoiceCaptureForeground()
    fun endVoiceCaptureForeground() = voiceNotification.endVoiceCaptureForeground()

    private val startup = ImeStartup(this)

    override fun onCreate() {
        startup.initialize()
        val app = org.fcitx.fcitx5.android.FcitxApplication.getInstance()
        org.fcitx.fcitx5.android.input.candidates.CandidateWarmup.start(app.directBootAwareContext, app.coroutineScope)
        fcitx = FcitxDaemon.connect(javaClass.name)
        engine.start(onEngineClientsChanged)
        pkgNameCache = PackageNameCache(this)
        imeWindow.observeSettings(fcitx)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            postFcitxJob {
                SubtypeManager.syncWith(enabledIme())
            }
        }
        super.onCreate()
        imeWindow.attach()
        if (inputIdle) sessionLifecycle.hide()
    }

    internal suspend fun rewriteExpandedSpelling(old: String, target: String) =
        hostComposition.rewriteExpandedSpelling(old, target)

    fun undoLastCommitAfterLongPress() = undo.undoLastCommitAfterLongPress()
    fun resetUndoCommitGuard() = undo.resetUndoCommitGuard()
    fun deleteWordBeforeCursor() = undo.deleteWordBeforeCursor()
    fun deleteWordBeforeCursorForRepeat() = undo.deleteWordBeforeCursorForRepeat()
    fun deleteSentenceBeforeCursor() = undo.deleteSentenceBeforeCursor()
    fun undoLastCommit() = undo.undoLastCommit()

    internal fun acceptsInputEvent(event: FcitxEvent<*>): Boolean = engine.acceptsInputEvent(event)
    internal suspend fun withdrawNativeLearning(epoch: String, ids: LongArray, revision: Long): Int =
        fcitx.runOnReady { withdrawLearning(epoch, ids, revision) }
    internal val learningEvidence = org.fcitx.fcitx5.android.input.learning.LearningEvidenceObserver(this)

    internal val commits = EditorCommits(this, hostComposition, undo, learningEvidence) { inputView }
    internal val engineEvents: EngineInputEvents =
        EngineInputEvents(this, hostComposition, undo, commits, learningEvidence, hardwareKeys) { translator }

    internal fun repairPartialOnset(prefix: String, panel: String, corrected: String) =
        hostComposition.repairPartialOnset(prefix, panel, corrected)

    internal fun stashPendingPartialText(text: String) = hostComposition.stashPendingPartialText(text)

    internal fun flushPendingPartialText(reason: String, panel: String = hostComposition.latestPanelPreedit) =
        hostComposition.flushPendingPartialText(reason, panel)

    internal suspend fun backspacePartialRemainder(engine: FcitxAPI, owner: Long, connection: InputConnection) =
        undo.backspacePartialRemainder(engine, owner, connection)

    /** C2 bounded read-back; partial windows, selections and ambiguous composition are rejected. */
    private val contextReader = EditorContextReader(this, selection, hostComposition) { editorActive }
    internal fun learningEvidenceSnapshot(stripComposition: Boolean) = contextReader.learningEvidenceSnapshot(stripComposition)

    internal suspend fun nativeSentenceCandidates(query: String): List<String> =
        fcitx.runOnReady { sentenceCandidates(query) }

    internal suspend fun nativeSentenceAlternatives(query: String): List<String> =
        fcitx.runOnReady { sentenceAlternatives(query) }

    internal fun correctionProtectedExpressions(): Set<String>? = try {
        org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate.APP.openHandle().use { permit ->
            val engine = org.fcitx.fcitx5.android.FcitxApplication.getInstance().directBootAwareContext
            org.fcitx.fcitx5.android.input.learning.ProtectedPhraseReader.read(
                engine.getExternalFilesDir(null) ?: engine.filesDir,
                org.fcitx.fcitx5.android.core.data.DataManager.dataDir
            ) {
                fcitx.runImmediatelyIfReady {
                    org.fcitx.fcitx5.android.data.pinyin.CustomPhraseManager.loadAdmitted(permit)
                }
            }?.plus(org.fcitx.fcitx5.android.input.voice.AccentLexicon.ProtectedCharacters)
        }
    } catch (_: Exception) { null }

    /** Main-thread literal keyboard action; native and pasted commits keep their original path. */
    fun commitDirectText(text: String, arithmeticToken: Long? = null) {
        val connection = currentInputConnection ?: return
        val owner = inputSessionId
        val movement = directEditGeneration
        // An explicit pair is already chosen by the user. Its inner caret does not depend on
        // automatic punctuation preferences or ExtractedText support in the host editor.
        if (text == "“”" || text == "‘’") {
            commitText(text, cursor = 1)
            return
        }
        if (owner == inputSessionId && connection === currentInputConnection && movement == directEditGeneration)
            commitText(text, arithmeticToken = arithmeticToken)
    }

    internal fun commitLocalCandidate(text: String, remainingDigits: String? = null) =
        edits.commitLocalCandidate(text, remainingDigits)
    /** One entry point for character reactions; the view is still the final motion gate. */
    internal fun characterAction(action: org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action) {
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.playAction(
            action,
            motionAllowed = true,
            reducedMotion = false,
            powerSave = org.fcitx.fcitx5.android.data.theme.ThemeManager.powerSaveMode
        )
    }

    internal data class ContextualUnitOffer(
        val suffix: String,
        val editor: EnglishHabitContext.Snapshot,
        val dispatched: Long,
        val unit: UnitConversionSuggestions.ContextualUnit,
    )

    internal fun arithmeticInputEpoch(): Long = ArithmeticCommittedSuggestions.epoch()

    internal fun traceArithmeticOffer(stage: () -> String) {
        if (BuildConfig.DEBUG && currentInputEditorInfo?.packageName == "org.fcitx.v058fixture") {
            android.util.Log.i("G58Probe", stage())
        }
    }

    internal fun readEnglishHabitContext() = contextReader.readEnglishHabitContext()
    internal fun contextualUnitOffer(suffix: String) = contextReader.contextualUnitOffer(suffix)
    internal fun commitContextualUnitOffer(offer: ContextualUnitOffer) = contextReader.commitContextualUnitOffer(offer)
    internal fun currentArithmeticOffer() = contextReader.currentArithmeticOffer()
    internal fun commitArithmeticOffer(offer: ArithmeticCommittedOffer.Offer) = contextReader.commitArithmeticOffer(offer)

    fun commitText(rawText0: String, cursor: Int = -1, arithmeticToken: Long? = null) {
        commits.commit(rawText0, cursor, arithmeticToken)
    }

    /** A verified full-code selection consumes the misspelling too, including leftover letters. */
    internal fun commitWholeReading(text: String, pendingCode: String? = null): Boolean {
        return commits.commit(text, -1, null, CommitRemainderPlanner.Plan.finish("whole-reading"), pendingCode = pendingCode)
    }

    internal fun finishEnglishForSwitch(switchEpoch: Long) = edits.finishEnglishForSwitch(switchEpoch)
    internal fun prepareModeReplay() = edits.prepareModeReplay()
    internal fun commitEnglishContraction(raw: String, text: String) = edits.commitEnglishContraction(raw, text)
    /**
     * Discard the engine composition on behalf of a caller that is *not* a native candidate commit
     * (aux chips, nine-key taps). Escape has to go first, otherwise `reset()` commits the leftover
     * preedit into the editor — the "点九键候选把拼音也打进去" residue. Chips used to call a bare
     * `reset()` inside their own job; routing them here keeps the order in exactly one place.
     */
    internal fun discardEngineComposition(reason: String, orderedClear: Boolean = false) {
        hostComposition.resetEnginePreedit(reason, orderedClear)
    }

    internal fun modeSpelling(): String = inputView?.pendingModeSpelling().orEmpty().ifEmpty {
        org.fcitx.fcitx5.android.input.candidates.horizontal.DoublePinyinStrip.remaining(currentPreeditCode)
    }

    internal fun detachModeSpelling() = edits.detachModeSpelling()
    fun deleteSelection() = editorSelection.deleteSelection()
    fun applySelectionOffset(offsetStart: Int, offsetEnd: Int = 0) = editorSelection.applySelectionOffset(offsetStart, offsetEnd)
    fun cancelSelection() = editorSelection.cancelSelection()
    internal fun restoreGestureSelection(
        owner: Long, movement: Long, connection: InputConnection?, start: Int, end: Int
    ) = editorSelection.restoreGestureSelection(owner, movement, connection, start, end)

    override fun onConfigurationChanged(newConfig: Configuration) {
        startup.configurationChanged(newConfig) { super.onConfigurationChanged(newConfig) }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        startup.windowShown()
    }
    override fun onCreateInputView(): View? {
        imeWindow.createViews()
        return null
    }

    internal fun compactKeyboardMode() = imeWindow.compactKeyboardMode()
    fun tabletSmallKeyboardMode(): Boolean = imeWindow.tabletSmallKeyboardMode()
    internal fun selectCompactKeyboard(mode: CompactKeyboard.Mode) = imeWindow.selectCompactKeyboard(mode)
    internal fun restoreFullKeyboard() = selectCompactKeyboard(CompactKeyboard.Mode.FULL)

    override fun setInputView(view: View) {
        super.setInputView(view)
        imeWindow.configureInputWindow(view)
    }

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) =
        imeWindow.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
    internal val isVivoGlobalSearch: Boolean
        get() = currentInputEditorInfo?.packageName == "com.vivo.globalsearch"

    override fun onComputeInsets(outInsets: Insets) = imeWindow.onComputeInsets(outInsets)

    // always show InputView since we delegate CandidatesView's visibility to it
    @SuppressLint("MissingSuperCall")
    override fun onEvaluateInputViewShown() = true

    fun superEvaluateInputViewShown() = super.onEvaluateInputViewShown()

    override fun onEvaluateFullscreenMode() = false

    private var consumedToolbarBack = false

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.repeatCount == 0) consumedToolbarBack = inputView?.dismissCandidateTools() == true
            if (consumedToolbarBack) return true
        }
        val editing = event.isPrintingKey || keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_DEL
        if (editing) inputView?.beforeExternalKey()
        // request to show floating CandidatesView when pressing physical keyboard
        if (inputDeviceMgr.evaluateOnKeyDown(event, this)) {
            val owner = inputSessionId
            val connection = currentInputConnection
            if (connection != null) postFcitxJob {
                if (owner == inputSessionId && connection === currentInputConnection) focus(true)
            }
            forceShowSelf()
        }
        val accepted = hardwareKeys.forward(event)
        if (accepted && currentInputConnection != null && editing) {
            org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.inputTyping()
            characterAction(
                if (keyCode == KeyEvent.KEYCODE_DEL)
                    org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.WARNING
                else org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.TYPING
            )
        }
        return accepted || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && consumedToolbarBack) {
            consumedToolbarBack = false
            return true
        }
        return hardwareKeys.forward(event) || super.onKeyUp(keyCode, event)
    }

    // Added in API level 14, deprecated in 29
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onViewClicked(focusChanged: Boolean) {
        super.onViewClicked(focusChanged)
        if (Build.VERSION.SDK_INT < 34) {
            inputDeviceMgr.evaluateOnViewClicked(this)
        }
    }

    @RequiresApi(34)
    override fun onUpdateEditorToolType(toolType: Int) {
        super.onUpdateEditorToolType(toolType)
        inputDeviceMgr.evaluateOnUpdateEditorToolType(toolType, this)
    }

    override fun onBindInput() = engine.bind()

    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        engine.subtypeChanged(newSubtype)
    }
    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        if (startup.restarting(attribute, restarting)) return
        undo.dropRecovery()
        outputs.abandon()
        ArithmeticCommittedSuggestions.inputDispatched()
        EmojiRecommendation.endSession()
        hostComposition.partial.take()
        learningEvidence.endSession()
        NineKeyLocalCandidates.clear()
        org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateFilter.clear()
        // 邮箱后缀是「光标前刚落了 @」的临时态，换编辑器/换会话一律不继承。
        org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.clearArmed()
        // P0-1: never carry a committed composition into a different editor.
        hostComposition.commitPreeditGuard.clear()
        sessionLifecycle.activate()
        engineEvents.englishPrefix.clear()
        revisions.editorChanged()
        undo.commitHistory.clear()
        // 三.4: a new editor is a new ranking bucket, and nothing from the previous one applies.
        undo.learning.start(attribute.packageName)
        undo.resetPress()
        imeWindow.clearAnchor()
        clearEditor.dismiss()
        // On restart the editor owns the initial range, even after an early selection callback.
        selection.resetTo(attribute.initialSelStart, attribute.initialSelEnd)
        hostComposition.resetComposingState()
        // Requirement: a new editor starts from an empty preedit; the previous editor's letters
        // (and any render still in flight for them) belong to a dead generation.
        PreeditLifecycle.onInputStart()
        val flags = CapabilityFlags.fromEditorInfo(attribute)
        learningEvidence.startSession()
        capabilityFlags = flags
        inputDeviceMgr.onStartInput(attribute)
        imeWindow.startKeyboardSession(attribute.packageName, restarting)
        if (!inputDeviceMgr.isVirtualKeyboard) currentInputConnection?.monitorCursorAnchor()
        val bindingUid = currentInputBinding?.uid
        val bindingPackage = bindingUid?.let { pkgNameCache.forUid(it) }
        val startSession = editorSession
        refreshLanguagePolicy(attribute)
        val engineFlags = languagePolicy.engineFlags(flags, attribute.imeOptions)
        if (!languagePolicy.acceptsUsEngine) englishKeyboardActive = false
        // wait until InputContext created/activated
        postFcitxJob {
            if (startSession != editorSession) return@postFcitxJob
            if (bindingUid != null && bindingPackage != null) activate(bindingUid, bindingPackage)
            // Clear the old field before changing its capability flags.
            if (restarting) focus(false)
            setCapFlags(engineFlags)
            // Restore before the first physical key, even if Android never opens
            // onStartInputView until after that key requested the candidate window.
            if (startSession == editorSession) {
                activateIme(languagePolicy.engine)
                // Native composition needs focus even when Android suppresses soft keys.
                focus(true)
            }
        }
        searchKeys.started(attribute, restarting)
    }

    /**
     * Item 2: Android's [switchInputMethod] hides the current IME window. The picker calls this
     * wrapper so the target keyboard can come back immediately; `requestShowSelf` is ignored
     * when another IME already owns the session, so this cannot fight the system.
     */
    fun switchInputMethodKeepingView(uniqueName: String) {
        switchInputMethod(uniqueName)
        scheduleShowSelf()
    }

    internal fun scheduleShowSelf() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        window?.window?.decorView?.postDelayed({ runCatching { requestShowSelf(0) } }, 120L)
    }

    /**
     * Item 4: the settings toolbar item leaves the IME window before launching `MainActivity`.
     * The input side never hides itself; after the external activity the next editor start
     * asks the system to show this keyboard again. UI callers should call this immediately
     * before `startActivity`.
     */
    fun requestResumeAfterExternalActivity() = startup.requestResume()

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) = startup.startView(info, restarting)

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        searchKeys.selectionChanged(oldSelEnd, newSelStart, newSelEnd)
        if (outputs.onSelection(newSelStart, newSelEnd, candidatesStart, candidatesEnd)) return
        editorSelection.onSelection(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        learningEvidence.editorChanged()
        inputView?.updateSelection(newSelStart, newSelEnd)
    }

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) = imeWindow.onUpdateCursorAnchorInfo(info)
    fun finishComposing() = hostComposition.finishComposing()

    @SuppressLint("RestrictedApi")
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !inputDeviceMgr.isVirtualKeyboard ||
            PasswordFieldPolicy.isPassword(currentInputEditorInfo)) return null
        return runCatching { buildInlineSuggestionsRequest() }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!inputDeviceMgr.isVirtualKeyboard) return false
        return inputView?.handleInlineSuggestions(response) == true
    }

    private fun closeHostPreedit() {
        runCatching {
            currentInputConnection?.let { hostComposition.closeHostComposition(it) }
            NineKeyLocalCandidates.clear()
        }
    }

    override fun onWindowHidden() {
        startup.endRotation()
        undo.dropRecovery()
        endTranslation()
        // 三.4 SWITCHED: keyboard dismissed with candidates still on screen — none was wanted.
        undo.learning.noteSwitchAway()
        // 收键盘前把部分提交暂存的字补落屏：窗口一关 currentInputConnection 就没了，暂存字会丢。
        runCatching { flushPendingPartialText("window-hidden") }
        // The editor may never get another onStartInput after an app switch.
        closeHostPreedit()
        hostComposition.resetEnginePreedit("window-hidden")
        Timber.d("candidate window hidden reason=%s", "ime-window-hidden")
        inputView?.hideCandidateSurfaces("ime-window-hidden")
        super.onWindowHidden()
        // Hide can precede finishInputView on some devices. Detach voice capture now.
        inputView?.finishInput()
        endVoiceCaptureForeground()
        sessionLifecycle.hide()
    }

    /**
     * §12①：候选浮层（CandidatesView 编号列表 + PopupWindow 系）必须跟输入法一起收掉。
     * mInputShown=true 时 onWindowHidden 不一定触发，所以 finish/hide 四个 hook 都调，幂等。
     */
    private fun hideCandidateOverlays(hook: String) {
        Timber.d("candidate surfaces hidden hook=%s", hook)
        runCatching { inputView?.hideCandidateSurfaces(hook) }
        hideNumberedCandidatesView(hook)
    }

    /** 编号候选浮层（CandidatesView）独立收口：几何守卫/收起回调都走这里，幂等。 */
    internal fun hideNumberedCandidatesView(reason: String) {
        Timber.d("candidate surfaces hidden hook=%s", reason)
        candidatesView?.visibility = android.view.View.INVISIBLE
    }

    // Never block the main thread on the engine while closing the IME.
    private fun resetCachedInputStateAsync() {
        lifecycleScope.launch(Dispatchers.Default) {
            runCatching { fcitx.runOnReady { resetCachedInputState() } }
                .onFailure { timber.log.Timber.w(it, "Cached input state reset deferred") }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        startup.endRotation()
        if (finishingInput) searchKeys.cancel()
        undo.dropRecovery()
        endTranslation()
        hideCandidateOverlays("finish-input-view")
        ArithmeticCommittedSuggestions.inputDispatched()
        // 三.4 SWITCHED: read the session before anything below resets the composition.
        undo.learning.noteSwitchAway()
        // Requirement: closing the view invalidates every pending preedit render.
        PreeditLifecycle.onInputFinish()
        // The character says goodbye only when the keyboard itself is dismissed, not on focus move.
        characterAction(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.GOODBYE)

        resetCachedInputStateAsync()
        inputView?.finishInput()
        endVoiceCaptureForeground()
        imeWindow.invalidateGeometry()
        inputDeviceMgr.onFinishInputView()
        currentInputConnection?.apply {
            flushPendingPartialText("finish-input-view")
            if (hostComposition.composing.isNotEmpty() && modeSpelling().isNotEmpty() && !englishKeyboardActive) {
                hostComposition.closeHostComposition(this)
            } else finishComposingText()
            monitorCursorAnchor(false)
        }
        EmojiRecommendation.endSession()
        hostComposition.resetComposingState()
        // Focus can move without onFinishInput on some editors; drop the engine preedit here so a
        // later reopen never starts from the previous field's pinyin.
        hostComposition.resetEnginePreedit("finish-input-view")
        sessionLifecycle.hide()
        val epoch = sessionLifecycle.epoch
        fcitx.runIfReady {
            if (sessionLifecycle.canRelease(epoch)) focus(false)
        }
        imeWindow.dismissDialog()
    }

    override fun onFinishInput() {
        startup.endRotation()
        searchKeys.cancel()
        undo.dropRecovery()
        endTranslation()
        hideCandidateOverlays("finish-input")
        ArithmeticCommittedSuggestions.inputDispatched()
        // 失焦前补一次落屏：这里原来直接清掉暂存字，用户选的字就永久丢了。
        runCatching { flushPendingPartialText("finish-input") }
        EmojiRecommendation.endSession()
        hostComposition.partial.take()
        // 三.4 SWITCHED: read the session before anything below resets the composition.
        undo.learning.noteSwitchAway()
        closeHostPreedit()
        hostComposition.resetEnginePreedit("finish-input")
        PreeditLifecycle.onInputFinish()
        learningEvidence.endSession()
        DraftRecoveryStore.clear(this)
        sessionLifecycle.finish()
        engineEvents.englishPrefix.clear()
        revisions.editorChanged()
        undo.commitHistory.clear()
        imeWindow.keyboardSession.finish(CompactKeyboard.mode())
        resetCachedInputStateAsync()
        clearEditor.dismiss()
        inputView?.finishInput()
        endVoiceCaptureForeground()
        Timber.d("onFinishInput")
        capabilityFlags = CapabilityFlags.DefaultFlags
    }

    override fun onUnbindInput() {
        startup.endRotation()
        learningEvidence.endSession()
        imeWindow.keyboardSession.finish(CompactKeyboard.mode())
        sessionLifecycle.finish()
        hardwareKeys.clear()
        editorSelection.unbind()
        // currentInputBinding can be null on some devices under some special Multi-screen mode
        val uid = currentInputBinding?.uid ?: return
        Timber.d("onUnbindInput: uid=$uid")
        val epoch = sessionLifecycle.epoch
        fcitx.runIfReady {
            if (sessionLifecycle.canDeactivate(epoch)) deactivate(uid)
        }
    }

    private val trimmer = InputCacheTrimmer(this)

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        trimmer.trim(level)
    }

    override fun onDestroy() {
        trimmer.cancel()
        endTranslation()
        learningEvidence.endSession()
        sessionLifecycle.destroy()
        imeWindow.stopObservingKeyboard()
        FcitxDaemon.removeClientsChangedListener(onEngineClientsChanged)
        inputView?.finishInput()
        clearEditor.dismiss()
        endVoiceCaptureForeground()
        imeWindow.stopObservingSettings()
        super.onDestroy()
        // Fcitx might be used in super.onDestroy()
        engine.disconnect()
    }

    fun showDialog(dialog: Dialog, onDismiss: (() -> Unit)? = null) = imeWindow.showDialog(dialog, onDismiss)
    @Suppress("ConstPropertyName")
    companion object {

        const val DeleteSurroundingFlag = "org.fcitx.fcitx5.android.DELETE_SURROUNDING"

        /** 三.4: deleting the last commit within this window counts as "selected then deleted". */
        const val DELETE_AFTER_COMMIT_WINDOW_MS = 1500L

        /** 部分提交暂存字在停顿时补一次落屏的等待时间。 */
        const val PENDING_PARTIAL_FLUSH_MS = 900L
    }
}
