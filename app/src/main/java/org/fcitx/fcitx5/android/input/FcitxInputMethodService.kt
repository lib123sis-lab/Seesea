/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace

import org.fcitx.fcitx5.android.core.Fcitx
import android.annotation.SuppressLint
import android.app.Dialog
import androidx.appcompat.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputMethodSubtype
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.view.updateLayoutParams
import androidx.core.view.doOnPreDraw
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.core.TextFormatFlag
import org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.StartupTrace
import org.fcitx.fcitx5.android.input.preedit.CommittedCandidateFilter
import org.fcitx.fcitx5.android.input.preedit.ComposingSpanApplier
import org.fcitx.fcitx5.android.input.preedit.ComposingStyle
import org.fcitx.fcitx5.android.input.preedit.FinishCommittedHostComposition
import org.fcitx.fcitx5.android.input.candidates.EnglishHabitContext
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedOffer
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedSuggestions
import org.fcitx.fcitx5.android.input.candidates.ArithmeticEditorPolicy
import org.fcitx.fcitx5.android.input.candidates.ArithmeticSuggestions
import org.fcitx.fcitx5.android.input.candidates.UnitConversionSuggestions
import org.fcitx.fcitx5.android.input.candidates.sentence.VerifiedSentencePrefix
import org.fcitx.fcitx5.android.input.preedit.CommitPreeditGuard
import org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner
import org.fcitx.fcitx5.android.input.preedit.DeleteBeforeCursorPlanner
import org.fcitx.fcitx5.android.input.preedit.LatinPreeditNormalizer
import org.fcitx.fcitx5.android.input.preedit.PartialCommitRange
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.preedit.PreeditTrace
import org.fcitx.fcitx5.android.core.SubtypeManager
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
import org.fcitx.fcitx5.android.data.keycustom.KeyBindings
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.input.voice.WarmVoiceModel
import org.fcitx.fcitx5.android.input.adaptive.FloatingAutoWindow
import org.fcitx.fcitx5.android.input.keyboard.EnglishLatinWidth
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.cursor.CursorRange
import org.fcitx.fcitx5.android.input.cursor.CursorTracker
import org.fcitx.fcitx5.android.utils.InputMethodUtil
import org.fcitx.fcitx5.android.utils.DraftRecoveryStore
import org.fcitx.fcitx5.android.utils.StorageBudget
import org.fcitx.fcitx5.android.utils.StaleEditGuard
import org.fcitx.fcitx5.android.utils.UiTiming
import org.fcitx.fcitx5.android.utils.alpha
import org.fcitx.fcitx5.android.utils.forceShowSelf
import org.fcitx.fcitx5.android.utils.inputMethodManager
import org.fcitx.fcitx5.android.utils.monitorCursorAnchor
import org.fcitx.fcitx5.android.utils.styledFloat
import org.fcitx.fcitx5.android.utils.withBatchEdit
import splitties.bitflags.hasFlag
import splitties.resources.styledColor
import timber.log.Timber
import kotlin.math.max

class FcitxInputMethodService : LifecycleInputMethodService() {

    private lateinit var fcitx: FcitxConnection

    /** Actual Fcitx IM identity, not the editor locale or a cached user choice. */
    @Volatile private var englishKeyboardActive = false
    internal fun isEnglishKeyboardActive(): Boolean = englishKeyboardActive

    fun updateEnglishKeyboardActive(active: Boolean) {
        englishKeyboardActive = active
    }

    private var jobs = Channel<Job>(capacity = Channel.UNLIMITED)

    private val hardwareKeys = HardwareKeyForwarder(this)

    private lateinit var pkgNameCache: PackageNameCache

    private lateinit var decorView: View
    private lateinit var contentView: FrameLayout
    private var inputView: InputView? = null
    private var candidatesView: CandidatesView? = null

    private val navbarMgr = NavigationBarManager()
    private val inputDeviceMgr = InputDeviceManager onChange@{
        configureInputWindow()
        val w = window.window ?: return@onChange
        navbarMgr.evaluate(w, useVirtualKeyboard = it)
        reevaluateIdleRelease()
    }

    private var capabilityFlags = CapabilityFlags.DefaultFlags

    private val selection = CursorTracker()
    private var translator: org.fcitx.fcitx5.android.input.translation.TranslationPanel? = null
    private var hostStart = -1
    private var hostEnd = -1

    private var liveOutput: LiveEditorOutput? = null

    private fun openLiveOutput(host: android.view.inputmethod.InputConnection, original: String): LiveEditorOutput {
        liveOutput?.abandon()
        val owner = editorSession
        return LiveEditorOutput(host, selection.latest.start, selection.latest.end, original) {
            owner == editorSession && host === hostConnection() && isInputViewShown &&
                currentInputEditorInfo != null && !PasswordFieldPolicy.isPassword(currentInputEditorInfo)
        }.also { liveOutput = it }
    }

    internal fun startVoiceOutput(): LiveEditorOutput? {
        val host = hostConnection() ?: return null
        if (translator != null || draftComposing() || pendingPartialText.isNotEmpty() ||
            selection.latest.start != selection.latest.end) return null
        val output = openLiveOutput(host, "")
        if (output.canPreview()) return output
        releaseVoiceOutput(output)
        return null
    }

    internal fun releaseVoiceOutput(output: LiveEditorOutput) {
        if (liveOutput === output) liveOutput = null
    }

    internal fun toggleTranslation() {
        if (translator != null) {
            endTranslation()
            return
        }
        openTranslation()
    }

    internal fun translateClipboardText(text: String): Boolean {
        if (text.isBlank()) {
            android.widget.Toast.makeText(this, R.string.hy_empty, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        if (translator == null && !openTranslation()) return false
        val panel = translator ?: return false
        panel.replaceFromClipboard(text)
        return true
    }

    private fun openTranslation(): Boolean {
        val host = hostConnection() ?: return false
        val view = inputView ?: return false
        if (PasswordFieldPolicy.isPassword(currentInputEditorInfo) || currentInputEditorInfo == null ||
            !isInputViewShown) {
            android.widget.Toast.makeText(this, R.string.hy_protected, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        val reading = if (draftComposing()) {
            NineKeyLocalCandidates.preedit().orEmpty().ifEmpty {
                PreeditLifecycle.lastShownPreedit.ifEmpty { composingText.toString() }
            }
        } else ""
        // Keep the engine and its candidate indices alive. Only detach the exact composing
        // span we own. No surrounding text deletion and no forced first candidate.
        if (composing.isNotEmpty()) {
            val raw = composingText.toString()
            val anchor = composing.start
            val detached = runCatching {
                TranslationHandoff.ownsSpan(anchor, composing.end, selection.latest.start,
                    selection.latest.end, raw, host.getTextBeforeCursor(raw.length, 0)) &&
                    host === hostConnection() && host.setComposingText("", 1)
            }.getOrDefault(false)
            if (!detached) {
                android.widget.Toast.makeText(this, R.string.hy_change, android.widget.Toast.LENGTH_SHORT).show()
                return false
            }
            selection.resetTo(anchor)
            composing.clear()
            composingText = FormattedText.Empty
            seatedRemainderStart = -1
            seatedRemainderText = ""
        }
        hostStart = selection.latest.start
        hostEnd = selection.latest.end
        val selected = if (hostStart != hostEnd) host.getSelectedText(0)?.toString().orEmpty() else ""
        val prefix = pendingPartialText
        if (reading.isEmpty() && prefix.isEmpty()) changeTranslationRoute()
        else {
            revisions.editorChanged()
            revisions.cursorChanged()
            commitHistory.clear()
            commitPreeditGuard.clear()
        }
        val live = openLiveOutput(host, selected)
        val panel = org.fcitx.fcitx5.android.input.translation.TranslationPanel(
            this, view.translationSlot, view.translationRail, view.translationSpeakers, selected, live, { endTranslation() }
        ) { text ->
            if (!live.finish(text)) {
                android.widget.Toast.makeText(this, R.string.hy_change, android.widget.Toast.LENGTH_SHORT).show()
            }
            endTranslation()
        }
        translator = panel
        view.resizeTranslation()
        routeDraft(panel.connection)
        selection.resetTo(selected.length)
        if (reading.isNotEmpty()) {
            PreeditLifecycle.onCompositionApplied(reading)
            panel.showPreedit(reading)
        } else if (prefix.isNotEmpty()) {
            panel.replaceFromClipboard(prefix)
        }
        return true
    }

    internal fun showTranslationPreedit(text: CharSequence) {
        translator?.showPreedit(text)
    }

    internal fun startTranslationVoice() {
        if (translator != null && isInputViewShown && !draftComposing()) inputView?.startTranslationVoice()
    }

    internal fun resizeTranslation() {
        inputView?.resizeTranslation()
    }

    internal fun syncDraftSelection(position: Int) {
        if (translator != null && position >= 0) selection.resetTo(position)
    }

    internal fun resetDraft() {
        if (translator == null) return
        pendingPartialText = ""
        revisions.cursorChanged()
        inputView?.clearTranslationKeys()
        resetComposingState()
        resetEnginePreedit("translation-clear")
        selection.resetTo(0)
    }

    private fun changeTranslationRoute() {
        revisions.editorChanged()
        commitHistory.clear()
        revisions.cursorChanged()
        pendingPartialText = ""
        commitPreeditGuard.clear()
        inputView?.clearTranslationKeys()
        resetComposingState()
        resetEnginePreedit("translation-route")
    }

    private fun endTranslation() {
        val panel = translator ?: return
        val output = liveOutput
        liveOutput = null
        translator = null
        panel.dispose()
        if (output?.touched == true) {
            hostStart = output.cursor
            hostEnd = hostStart
        }
        inputView?.resizeTranslation()
        changeTranslationRoute()
        routeDraft(null)
        selection.resetTo(hostStart, hostEnd)
    }

    val currentInputSelection: CursorRange
        get() = selection.latest

    private val composing = CursorRange()

    /**
     * 上一次部分提交后重新落座的剩余拼音（`setComposingText(remainder)`）的起点与文本。
     *
     * 下一次提交时如果 composition 恰好等于这个 remainder，说明 span 就是自己写的，替换起点
     * 必须用它——不能相信可能落后一帧的 `composing.start`（v0.5.8「陈隆只出隆」的根因）。
     */
    private var seatedRemainderStart = -1
    @Volatile private var seatedRemainderText = ""
    private var seatedRemainderKeyEpoch = 0L
    private var composingText = FormattedText.Empty
    /** Last composition applied by this service, available only while its composing range is live. */
    internal fun appliedHostComposition(): String? =
        if (currentInputConnection != null && composing.isNotEmpty()) composingText.toString() else null

    internal fun canCommitVerifiedSentencePrefix(prefix: VerifiedSentencePrefix): Boolean =
        pendingPartialText.isEmpty() && flushedPartialPrefix.isEmpty() &&
            editorActive && isInputViewShown && prefix.matchesComposition(latestPanelPreedit) &&
            (appliedHostComposition()?.let(prefix::matchesComposition) ?: true)

    internal fun commitVerifiedSentencePrefix(prefix: VerifiedSentencePrefix): Boolean {
        if (!canCommitVerifiedSentencePrefix(prefix)) return false
        val connection = currentInputConnection ?: return false
        val caret = selection.latest
        if (caret.start < 0 || caret.start != caret.end) return false
        val composition = appliedHostComposition()
        if (composition != null) {
            val editorStillComposing = runCatching {
                connection.getTextBeforeCursor(composition.length, 0)?.toString() == composition
            }.getOrDefault(false)
            if (!editorStillComposing) return false
        }
        val remainder = CommitRemainderPlanner.plan(latestPanelPreedit, prefix.text)
        commitTextInternal(prefix.text, cursor = -1, arithmeticToken = null, verifiedRemainder = remainder)
        return true
    }
    /** Ignores the stale preedit event that can follow a candidate commit. */
    private val commitPreeditGuard = CommitPreeditGuard()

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
        composing.isNotEmpty() || PreeditLifecycle.isComposing || NineKeyLocalCandidates.preedit() != null

    internal fun noteKeyDispatched(invalidateArithmetic: Boolean = true) {
        translator?.onKeyboardInput()
        if (invalidateArithmetic) ArithmeticCommittedSuggestions.inputDispatched()
        revisions.keyDispatched()
        commitPreeditGuard.clear()
        // 候选栏的 preedit 条走 PreeditLifecycle 自己的回显窗口：只清服务层守卫不够，
        // 用户提交后马上重打同一串拼音时，条上的预览会被 UI 侧的门继续吞掉（预览拼音消失）。
        // 真实按键一到就解除两处守卫，窗口只兜「没有任何按键」的异常回显。
        PreeditLifecycle.clearEcho()
    }

    init {
        // P0-1 `preedit-trace` is a diagnostic: arm it in debug builds only, so release keeps the
        // exact previous behaviour (no DebugBus traffic, no Timber lines on the IME thread).
        PreeditTrace.enabled = BuildConfig.DEBUG
    }

    /**
     * R1: the engine preedit without syllable separators, e.g. `nihao` for "ni hao".
     * The candidate strip uses it as the personal-ranking key for 26-key input, where there is
     * no nine-key digit run to rank by.
     */
    val currentPreeditCode: String
        // A Choreographer frame can still render a strip during `onDestroy`, when the daemon
        // connection is already gone: `runImmediately` then throws IllegalStateException and used
        // to crash the IME (FcitxDaemon.kt:88 <- renderCandidates). Ranking without a code is the
        // correct degraded behaviour for that frame.
        get() = runCatching {
            fcitx.runImmediately {
                composingText.toString().replace(" ", "").ifEmpty {
                    clientPreeditCached.toString().replace(" ", "").ifEmpty {
                        inputPanelCached.preedit.toString().replace(" ", "")
                    }
                }
            }
        }.getOrElse { "" }

    private fun resetComposingState() {
        composing.clear()
        composingText = FormattedText.Empty
        flushedPartialPrefix = ""
        // Single truth for "is a composition open": once the internal state is gone the preedit
        // strip must not paint engine text again until the next non-empty composition applies.
        PreeditLifecycle.onCompositionApplied("")
    }

    val directEditGeneration: Long get() = revisions.movement

    private var cursorUpdateIndex: Int = 0

    private var highlightColor: Int = 0x66008577 // material_deep_teal_500 with alpha 0.4

    private val prefs = AppPrefs.getInstance()
    // The row was removed from the correction page: inline suggestions are now a fixed behaviour.
    // The old "inline_suggestions" key is intentionally left untouched for downgrade safety.
    private val inlineSuggestions = true
    private val ignoreSystemCursor by prefs.advanced.ignoreSystemCursor

    private val recreateInputViewPrefs: Array<ManagedPreference<*>> = arrayOf(
        prefs.keyboard.showNumberRow,
        prefs.keyboard.expandKeypressArea,
        prefs.advanced.disableAnimation,
        prefs.advanced.ignoreSystemWindowInsets,
    )

    private val layoutLifecycle = KeyboardLayoutLifecycle()

    private fun canReuseCurrentViews() = layoutLifecycle.canReuse(
        alive = inputView?.isDisposed == false,
        attached = inputView?.parent != null,
        candidatesAttached = candidatesView?.parent != null,
        style = ThemeManager.styleRevision,
    )

    private fun replaceInputView(theme: Theme): InputView {
        endTranslation()
        val newInputView = InputView(this, fcitx, theme)
        // 新视图 = 新一代布局，阶段从 VIEW_READY 起算，挂好之后才推进到 THEME_APPLIED。
        layoutLifecycle.begin()
        setInputView(newInputView)
        inputDeviceMgr.setInputView(newInputView)
        navbarMgr.setupInputView(newInputView)
        inputView = newInputView
        layoutLifecycle.applied(ThemeManager.styleRevision)
        return newInputView
    }

    private fun replaceCandidateView(theme: Theme): CandidatesView {
        val newCandidatesView = CandidatesView(this, fcitx, theme)
        // replace CandidatesView manually
        contentView.removeView(candidatesView)
        // put CandidatesView directly under content view
        contentView.addView(newCandidatesView)
        inputDeviceMgr.setCandidatesView(newCandidatesView)
        navbarMgr.setupInputView(newCandidatesView)
        candidatesView = newCandidatesView
        return newCandidatesView
    }

    private fun replaceInputViews(theme: Theme) {
        navbarMgr.evaluate(window.window!!)
        replaceInputView(theme)
        replaceCandidateView(theme)
    }

    @Keep
    private val recreateInputViewListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        replaceInputView(ThemeManager.activeTheme)
    }

    private val keyCustomPreferences by lazy { KeyCustomStore.preferences(this) }
    private val bindingToolbar by lazy { org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences.preferences(this) }
    private val bindingModes by lazy {
        getSharedPreferences(org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore.PREFS, MODE_PRIVATE)
    }
    // A toolbar move updates two orders and sometimes the hidden set in one edit. Rebuild once
    // after all listeners ran, never in the middle of a button callback or a restore transaction.
    private val keyRefreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var requireFullKeyRefresh = false
    private val refreshBoundKeys = Runnable {
        val full = requireFullKeyRefresh
        requireFullKeyRefresh = false
        val current = inputView
        if (current != null && (full || !current.refreshLetterBindings())) {
            val active = editorActive && isInputViewShown
            val view = replaceInputView(ThemeManager.activeTheme)
            if (active) currentInputEditorInfo?.let { view.startInput(it, capabilityFlags, restarting = true) }
        }
    }
    private val keyCustomChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        val affected = when (prefs) {
            keyCustomPreferences -> KeyCustomStore.requiresNewKeys(key)
            bindingModes -> (key == null || key == "enabled") && KeyBindings.hasTools(this)
            else -> when (key) {
                null, "lift-left", "lift-right", "ink-center" -> true
                "hidden", "order", "grid-order" -> KeyBindings.hasTools(this)
                else -> false
            }
        }
        if (affected && inputView != null) {
            // Saving a key can also write default lift shortcuts. KeyBindings.load includes
            // these, so a real change to one of them is detected as a non-letter edit.
            val bindingEdit = when (prefs) {
                keyCustomPreferences -> key == KeyBindings.ENTRIES
                bindingToolbar -> key == "lift-left" || key == "lift-right" || key == "ink-center"
                else -> false
            }
            // Keep structural or availability changes sticky across a coalesced restore.
            if (!bindingEdit) requireFullKeyRefresh = true
            keyRefreshHandler.removeCallbacks(refreshBoundKeys)
            keyRefreshHandler.post(refreshBoundKeys)
        }
    }

    @Keep
    private val recreateCandidatesViewListener = ManagedPreferenceProvider.OnChangeListener {
        replaceCandidateView(ThemeManager.activeTheme)
    }

    private var themeStyleRevision=ThemeManager.styleRevision

    // The theme a view was built with. Runtime bindings update in place, but a few
    // views (e.g. NavigationBarManager, expanded candidate layout) read palette
    // colors once at creation, so a palette change rebuilds the current IME views.

    @Keep
    private val onThemeChangeListener = ThemeManager.OnThemeChangeListener { theme ->
        if (inputView != null) {
            if (themeStyleRevision != ThemeManager.styleRevision) {
                themeStyleRevision = ThemeManager.styleRevision
                replaceInputViews(theme)
            } else {
                inputView?.applyTheme(theme)
                candidatesView?.applyTheme(theme)
            }
            navbarMgr.evaluate(window.window!!)
            navbarMgr.update(window.window!!)
        }
    }

    /**
     * Post a fcitx operation to [jobs] to be executed
     *
     * Unlike `fcitx.runOnReady` or `fcitx.launchOnReady` where
     * subsequent operations can start if the prior operation is not finished (suspended),
     * [postFcitxJob] ensures that operations are executed sequentially.
     */
    fun postFcitxJob(block: suspend FcitxAPI.() -> Unit): Job {
        return postEngineJob { fcitx.runOnReady(block) }
    }

    suspend fun awaitFcitxJob(block: suspend FcitxAPI.() -> Unit) {
        QueuedOperation.await(::postEngineJob) { fcitx.runOnReady(block) }
    }

    private val inputOwnerToken = Any()
    private fun postEngineJob(block: suspend () -> Unit): Job {
        val owner = NativeInputOwnership.Owner(inputOwnerToken, inputSessionId, currentInputConnection)
        val job = fcitx.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            NativeInputOwnership.inScope(owner) { block() }
        }
        if (jobs.trySend(job).isFailure) job.cancel()
        return job
    }

    @Volatile private var inputIdle = true
    @Volatile private var editorActive = false
    @Volatile private var physicalEditorActive = false
    @Volatile private var serviceDestroyed = false
    @Volatile private var idleEpoch = 0L
    private var idleJob: Job? = null
    private val revisions = EditorRevisions()
    private val editorSession get() = revisions.session
    val inputSessionId: Long get() = editorSession
    private val clearEditor = ClearEditorConfirmation(this, selection)
    private val voiceNotification = VoiceCaptureNotification(this)

    // Clients can leave on a worker thread; IME state and Job ownership stay on Main.
    private val onEngineClientsChanged: () -> Unit = {
        lifecycleScope.launch { reevaluateIdleRelease() }
        Unit
    }

    private fun updatePhysicalEditorState() {
        physicalEditorActive = editorActive && !inputDeviceMgr.isVirtualKeyboard &&
            currentInputConnection != null
    }

    private fun markInputActive() {
        inputIdle = false
        editorActive = true
        idleEpoch++
        idleJob?.cancel()
        idleJob = null
        updatePhysicalEditorState()
        ClipboardManager.setInputActive(true)
    }

    /** Restart the one-shot deadline only when release eligibility changes. */
    private fun reevaluateIdleRelease() {
        if (serviceDestroyed) return
        updatePhysicalEditorState()
        if (!inputIdle) return
        idleEpoch++
        idleJob?.cancel()
        idleJob = null
        scheduleIdleRelease()
    }

    private fun scheduleIdleRelease() {
        if (serviceDestroyed) return
        inputIdle = true
        updatePhysicalEditorState()
        // Clipboard listening follows editor use, not the native engine's cache timer.
        ClipboardManager.setInputActive(physicalEditorActive)
        if (idleJob?.isActive == true) return
        val expectedEpoch = idleEpoch
        // LAZY ensures the slot is assigned before either completion or cancellation.
        val job = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                delay(AdaptiveInputPolicy.idleDelayMs)
                if (!inputIdle || physicalEditorActive || serviceDestroyed) return@launch
                Timber.d("Idle release requested")
                // A recently used voice model already has a memory-aware expiry. Pressure,
                // power saving and entering another model still evict it immediately.
                org.fcitx.fcitx5.android.core.runtime.ModelResidency.editorIdle(AdaptiveInputPolicy.canPrewarm)
                releaseRebuildableCaches()
                // Saving/releasing a stopped engine must never restart it.
                FcitxDaemon.pauseIfOnlyClient(this@FcitxInputMethodService.javaClass.name) {
                    inputIdle && !physicalEditorActive && !serviceDestroyed && idleEpoch == expectedEpoch
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Idle release skipped")
            } finally {
                // An old cancelled task must not clear its replacement.
                if (idleJob === currentCoroutineContext()[Job]) idleJob = null
            }
        }
        idleJob = job
        job.start()
    }

    fun confirmClearEditor(dialogContext: Context, originalStart: Int = -1, originalEnd: Int = -1) =
        clearEditor.show(dialogContext, originalStart, originalEnd, translator)

    private fun invalidateCommitRecovery() {
        recovery = null
        learning.lastCommittedLength = 0
        learning.lastCommittedAtMs = 0L
        learning.lastCommittedWord = null
        learning.lastCommittedCode = null
    }

    /** The shortcut targets the routed connection, including a translation draft. */
    internal suspend fun clearBoundEditor(ic: InputConnection, current: () -> Boolean): Boolean {
        if (!current()) return false
        takePendingPartialText() // also cancel the delayed partial-candidate commit
        latestPanelPreedit = ""
        seatedRemainderStart = -1
        seatedRemainderText = ""
        invalidateCommitRecovery()
        resetComposingState()
        PreeditLifecycle.onCompositionClosed()
        commitHistory.clear()
        DraftRecoveryStore.clear(this)
        val panel = translator
        if (panel != null) {
            if (ic !== panel.connection) return false
            panel.clearDraft()
            return true
        }
        val previous = selection.latest
        if (!ic.clearConfirmedEditorSelection(previous.start, previous.end, current)) return false
        selection.predict(0)
        return true
    }

    /** Preserve a visible reading once before changing the selection or inserting a clip. */
    internal fun finishBoundComposition(ic: InputConnection, local: String?) {
        flushPendingPartialText("editor-command")
        if (composing.isEmpty() && !local.isNullOrEmpty()) {
            val next = selection.latest.start + local.length
            selection.predictIfAccepted(next, next) { ic.commitText(local, 1) }
        }
        finishComposing()
        translator?.showPreedit("")
    }

    // The translation draft interprets every editor action as a request to translate.
    internal fun performBoundAction(ic: InputConnection, action: Int): Boolean =
        translator == null && ic === currentInputConnection && ic.performEditorAction(action)

    internal fun selectAllBoundText(ic: InputConnection): Boolean {
        val panel = translator ?: return ic.performContextMenuAction(android.R.id.selectAll)
        val length = panel.connection.editable?.length ?: return false
        if (ic !== panel.connection || !ic.setSelection(0, length)) return false
        // The draft's cursor callback reports only the end. Paste replaces the whole range.
        selection.resetTo(0, length)
        return true
    }

    internal fun pasteBoundText(ic: InputConnection, text: String?): Boolean {
        // Delegate non-text clips to the host. Never forward a draft action to that host.
        val start = selection.latest.start
        val accepted = if (text == null) {
            translator == null && ic.performContextMenuAction(android.R.id.paste)
        } else {
            val next = start + text.length
            selection.predictIfAccepted(next, next) { ic.commitText(text, 1) }
        }
        if (accepted) {
            invalidateCommitRecovery()
            commitHistory.recordPaste(text, start, PasswordFieldPolicy.allowsLearning(currentInputEditorInfo))
        }
        return accepted
    }

    fun beginVoiceCaptureForeground() = voiceNotification.beginVoiceCaptureForeground()
    fun endVoiceCaptureForeground() = voiceNotification.endVoiceCaptureForeground()

    private var lastConfiguration: Configuration? = null

    override fun onCreate() {
        lastConfiguration = Configuration(resources.configuration)
        val app = org.fcitx.fcitx5.android.FcitxApplication.getInstance()
        org.fcitx.fcitx5.android.input.candidates.CandidateWarmup.start(app.directBootAwareContext, app.coroutineScope)
        fcitx = FcitxDaemon.connect(javaClass.name)
        // 首次打字延迟 trace：connect() 之后引擎可能仍在 STARTING（词表加载）。后台等它 READY
        // 并打点，主线程不阻塞；超时/失败只记日志，不影响输入。
        StartupTrace.mark("ime.connected")
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                fcitx.runOnReady { StartupTrace.mark("engine.ready") }
                // CustomPhraseManager JNI needs the engine's HOME and StandardPaths initialized.
                org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.reload()
            }.onFailure { Timber.w(it, "engine ready trace failed") }
        }
        // CandidateWarmup owns the lexicon worker. The shard itself reports readiness.
        FcitxDaemon.addClientsChangedListener(onEngineClientsChanged)
        lifecycleScope.launch {
            jobs.consumeEach { it.join() }
        }
        lifecycleScope.launch {
            fcitx.runImmediately { eventFlow }.collect {
                handleFcitxEvent(it)
            }
        }
        pkgNameCache = PackageNameCache(this)
        recreateInputViewPrefs.forEach {
            it.registerOnChangeListener(recreateInputViewListener)
        }
        keyCustomPreferences.registerOnSharedPreferenceChangeListener(keyCustomChangeListener)
        bindingToolbar.registerOnSharedPreferenceChangeListener(keyCustomChangeListener)
        bindingModes.registerOnSharedPreferenceChangeListener(keyCustomChangeListener)
        prefs.candidates.registerOnChangeListener(recreateCandidatesViewListener)
        ThemeManager.addOnChangedListener(onThemeChangeListener)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            postFcitxJob {
                SubtypeManager.syncWith(enabledIme())
            }
        }
        super.onCreate()
        decorView = window.window!!.decorView
        contentView = decorView.findViewById(android.R.id.content)
        if (inputIdle) scheduleIdleRelease()
    }

    private fun handleFcitxEvent(event: FcitxEvent<*>) {
        if (!acceptsInputEvent(event)) return
        learningEvidence.onEvent(event)
        if (event is FcitxEvent.InputPanelEvent) {
            // 117: keep the most recent preedit so a process kill mid-composition does not lose it.
            DraftRecoveryStore.update(
                this,
                event.data.preedit.toString(),
                translator != null || PasswordFieldPolicy.isPassword(currentInputEditorInfo)
            )
            // Publish the composition the strip may paint. The panel can be the only preedit
            // source for a keystroke, so without this a first frame would be dropped by the hard
            // gate until the next key. A stale echo of the committed composition is filtered by
            // the guard first, so this cannot reopen the gate after上屏.
            val panelPreedit = event.data.preedit.toString()
            if (panelPreedit != latestPanelPreedit) translator?.onKeyboardInput()
            latestPanelPreedit = panelPreedit
            if (panelPreedit.isEmpty() && composing.isEmpty()) {
                PreeditLifecycle.onCompositionApplied("")
            } else if (panelPreedit.isNotEmpty() && !commitPreeditGuard.shouldIgnore(panelPreedit)) {
                extendSeatedRemainderFromPanel(event.data.preedit)
                PreeditLifecycle.onCompositionApplied(panelPreedit)
            }
        }
        when (event) {
            is FcitxEvent.CandidateListEvent -> {
                // 三.4: the visible strip is a negative sample source; keep only what it shows.
                learning.visibleCandidateWords = event.data.candidates.asSequence()
                    .filter { it.isNotBlank() }
                    .take(VISIBLE_CANDIDATE_WORD_LIMIT)
                    .toList()
            }

            is FcitxEvent.CommitStringEvent -> {
                DraftRecoveryStore.clear(this)
                val text = if (englishKeyboardActive) EnglishLatinWidth.normalize(event.data.text)
                    else event.data.text
                val echo = englishEcho
                englishEcho = null
                if (echo != null && echo.session == inputSessionId && echo.epoch == keyDispatchEpoch &&
                    englishKeyboardActive && echo.raw == text && android.os.SystemClock.uptimeMillis() <= echo.deadline
                ) return
                learningEvidence.nativeCommit(text, event.data.cursor, event.data.learningReceipt) {
                    val receipt = event.data.learningReceipt
                    val candidate = if (receipt.isNullOrEmpty()) text in learning.visibleCandidateWords
                        else receipt.size == 4 && receipt[3] == text && receipt[2] == currentSessionCode()
                    commitTextInternal(text, event.data.cursor, null, nativeCandidate = candidate, fromEngine = true)
                }
            }
            is FcitxEvent.KeyEvent -> event.data.let event@{
                if (it.states.virtual) {
                    // KeyEvent from virtual keyboard
                    when (it.sym.sym) {
                        FcitxKeyMapping.FcitxKey_BackSpace -> handleBackspaceKey()
                        FcitxKeyMapping.FcitxKey_Return -> handleReturnKey()
                        FcitxKeyMapping.FcitxKey_Left -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
                        FcitxKeyMapping.FcitxKey_Right -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
                        else -> if (it.unicode > 0) {
                            val character = Character.toString(it.unicode)
                            commitText(if (englishKeyboardActive) EnglishLatinWidth.normalize(character) else character)
                        } else {
                            Timber.w("Unhandled virtual key event")
                        }
                    }
                } else {
                    // KeyEvent from physical keyboard (or input method engine forwardKey)
                    // use cached event if available
                    if (hardwareKeys.consume(it.timestamp)) return@event
                    // simulate key event
                    val keyCode = it.sym.keyCode
                    if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                        // recognized keyCode
                        val eventTime = SystemClock.uptimeMillis()
                        if (it.up) {
                            sendUpKeyEvent(eventTime, keyCode, it.states.metaState)
                        } else {
                            sendDownKeyEvent(eventTime, keyCode, it.states.metaState)
                        }
                    } else {
                        // no matching keyCode, commit character once on key down
                        if (!it.up && it.unicode > 0) {
                            val character = Character.toString(it.unicode)
                            commitText(if (englishKeyboardActive) EnglishLatinWidth.normalize(character) else character)
                        } else {
                            Timber.w("Unhandled Fcitx key event")
                        }
                    }
                }
            }
            is FcitxEvent.ClientPreeditEvent -> {
                Timber.d("client-preedit length=%d", event.data.toString().length)
                updateComposingText(if (englishKeyboardActive) EnglishLatinWidth.normalize(event.data) else event.data)
            }
            is FcitxEvent.DeleteSurroundingEvent -> {
                val (before, after) = event.data
                handleDeleteSurrounding(before, after)
            }
            is FcitxEvent.IMChangeEvent -> {
                englishKeyboardActive = event.data.uniqueName == "keyboard-us"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val im = event.data.uniqueName
                    val subtype = SubtypeManager.subtypeOf(im) ?: return
                    skipNextSubtypeChange = im
                    // [^1]: notify system that input method subtype has changed
                    switchInputMethod(InputMethodUtil.componentName, subtype)
                }
            }
            is FcitxEvent.StatusAreaEvent -> {
                englishKeyboardActive = event.data.im.uniqueName == "keyboard-us"
            }
            else -> {}
        }
        // The current view must see the same event after it has updated editor ownership and
        // composition state, even when the host receives only the input-panel callback.
        if (inputDeviceMgr.isVirtualKeyboard) inputView?.dispatchFcitxEvent(event)
        else candidatesView?.dispatchFcitxEvent(event)
    }

    /** Rewrite just the changed suffix in one serialized engine job. A virtual key
     * must never be sent on the strength of the (possibly lagging) host span alone. */
    internal suspend fun rewriteExpandedSpelling(old: String, target: String): Boolean {
        val owner = inputSessionId
        val connection = currentInputConnection ?: return false
        val movement = directEditGeneration
        val epoch = keyDispatchEpoch
        val keep = old.commonPrefixWith(target)
        if (keep.isEmpty() || old == target || target.any { it !in 'a'..'z' }) return false
        val seated = seatedRemainderText == old && PreeditLifecycle.seatedRemainderText == old
        val prefix = if (seated) flushedPartialPrefix else ""
        fun ownsSpan() = composingText.toString() == old && composing.start == seatedRemainderStart &&
            selection.latest.start == composing.end && selection.latest.end == composing.end
        if (seated && !ownsSpan()) return false
        fun current() = owner == inputSessionId && connection === currentInputConnection &&
            movement == directEditGeneration && epoch == keyDispatchEpoch && editorActive
        var success = false
        awaitFcitxJob {
            fun matches(expected: String): Boolean {
                val panel = inputPanelCached.preedit
                val raw = panel.toString()
                return current() && (panel.cursor < 0 || panel.cursor == raw.length) &&
                    CommitRemainderPlanner.panelSpelling(raw, prefix) == expected
            }
            var code = old
            if (!matches(code)) return@awaitFcitxJob
            while (code.length > keep.length) {
                sendKey(KeySym(FcitxKeyMapping.FcitxKey_BackSpace), KeyStates.Virtual)
                code = code.dropLast(1)
                if (!matches(code)) return@awaitFcitxJob
            }
            for (ch in target.drop(keep.length)) {
                sendKey(ch)
                code += ch
                if (!matches(code)) return@awaitFcitxJob
            }
            success = true
        }
        if (!success || !current()) return false
        if (seated) {
            if (!ownsSpan()) return false
            updateComposingText(FormattedText(arrayOf(target), intArrayOf(TextFormatFlag.HighLight.flag), target.length))
            if (composingText.toString() != target) return false
            seatedRemainderText = target
            seatedRemainderKeyEpoch = epoch
            PreeditLifecycle.markSeatedRemainder(target)
        }
        return true
    }

    /**
     * The 26-key panel can contain the new spelling without a client-preedit event. Only extend
     * the host span that still belongs to the partial commit, after actual keyboard dispatch.
     */
    private fun extendSeatedRemainderFromPanel(panel: FormattedText) {
        val current = seatedRemainderText
        if (!inputDeviceMgr.isVirtualKeyboard || NineKeyLocalCandidates.preedit() != null ||
            current.isEmpty() || PreeditLifecycle.seatedRemainderText != current ||
            composingText.toString() != current || composing.start != seatedRemainderStart ||
            selection.latest.start != composing.end || selection.latest.end != composing.end
        ) return
        val raw = panel.toString()
        if (panel.cursor >= 0 && panel.cursor != raw.length) return
        val next = CommitRemainderPlanner.appendedPanelSpelling(
            current, CommitRemainderPlanner.panelSpelling(raw, flushedPartialPrefix) ?: return,
            keyDispatchEpoch - seatedRemainderKeyEpoch,
        ) ?: return
        val text = FormattedText(arrayOf(next), intArrayOf(TextFormatFlag.HighLight.flag), next.length)
        updateComposingText(text)
        if (composingText.toString() == next) {
            seatedRemainderKeyEpoch += next.length - current.length
            seatedRemainderText = next
            PreeditLifecycle.markSeatedRemainder(next)
        }
    }

    private fun handleDeleteSurrounding(before: Int, after: Int) {
        val ic = currentInputConnection ?: return
        org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.clearArmed()
        if (before > 0) {
            selection.predictOffset(-before)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            ic.deleteSurroundingTextInCodePoints(before, after)
        } else {
            ic.deleteSurroundingText(before, after)
        }
    }

    private fun handleBackspaceKey() {
        // U5：长按撤销刚执行过，同一次按压残留的 Repeat 退格不再删字（抬指/下一次按下解除）。
        if (undoJustRanForPress) return
        val lastSelection = selection.latest
        if (lastSelection.isNotEmpty()) {
            selection.predict(lastSelection.start)
        } else if (lastSelection.start > 0) {
            selection.predictOffset(-1)
        }
        // In practice nobody (apart form ourselves) would set `privateImeOptions` to our
        // `DeleteSurroundingFlag`, leading to a behavior of simulating backspace key pressing
        // in almost every EditText.
        if (currentInputEditorInfo.privateImeOptions != DeleteSurroundingFlag ||
            currentInputEditorInfo.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL
        ) {
            learning.noteDeletedAfterCommitIfRecent()
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            return
        }
        if (lastSelection.isEmpty()) {
            if (lastSelection.start <= 0) {
                learning.noteDeletedAfterCommitIfRecent()
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                return
            }
            learning.noteDeletedAfterCommitIfRecent()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                currentInputConnection.deleteSurroundingTextInCodePoints(1, 0)
            } else {
                currentInputConnection.deleteSurroundingText(1, 0)
            }
        } else {
            learning.noteDeletedAfterCommitIfRecent()
            currentInputConnection.commitText("", 0)
        }
    }

    /**
     * U5：长按退格撤销「上一次上字」——把上一次提交的整段文本删掉。
     *
     * 触发条件全部收在纯函数 [canUndoLastCommit] 里：preedit 为空、上一次提交在
     * [UNDO_COMMIT_WINDOW_MS] 内、且知道那次提交的字符数。删除复用既有回退路径
     * [handleBackspaceKey]（内部按编辑器决定 deleteSurroundingText 还是模拟 Backspace 键事件），
     * 按提交长度逐字删；找不到可删文本时不做任何事。
     *
     * @return true 表示执行了撤销；false 表示调用方应退化为普通长按连删（本方法无副作用）。
     *
     * 命名注意：本类已有一个给「双指手势撤销」用的 [undoLastCommit]（按 recentCommits 栈回退），
     * 长按退格是独立入口，因此不做同签名重载。
     */
    fun undoLastCommitAfterLongPress(): Boolean {
        if (!canUndoLastCommit(
                nowMs = SystemClock.elapsedRealtime(),
                lastCommitAtMs = learning.lastCommittedAtMs,
                preeditEmpty = composingText.isEmpty(),
                committedLength = learning.lastCommittedLength
            )
        ) return false
        val ic = currentInputConnection ?: return false
        val length = learning.lastCommittedLength
        // 光标前真的还有那一段上字文本才删：用户可能已自行清空/改写，绝不越界删别人的内容。
        val before = ic.getTextBeforeCursor(length * 2, 0)?.toString().orEmpty()
        if (before.isEmpty()) return false
        val word = learning.lastCommittedWord
        if (!word.isNullOrEmpty() && !before.endsWith(word)) return false
        val available = DeleteBeforeCursorPlanner.codePointCount(before)
        // 一次性消费撤销机会，连续两次长按不会删掉更早的内容。
        learning.lastCommittedLength = 0
        learning.lastCommittedAtMs = 0L
        learning.lastCommittedWord = null
        learning.lastCommittedCode = null
        repeat(minOf(length, available)) { handleBackspaceKey() }
        // 手指仍按着：本次按压残留的 Repeat 事件不得继续删字。
        undoJustRanForPress = true
        return true
    }

    /** U5：退格键新的按下/抬起序列开始，解除撤销守卫，恢复普通长按连删。 */
    fun resetUndoCommitGuard() {
        undoJustRanForPress = false
        recovery?.gesture(keyDispatchEpoch)
    }

    private fun deleteBeforeCursor(count: Int): Boolean {
        if (count <= 0) return false
        val ic = currentInputConnection ?: return false
        // P0-2 belt and braces: an inflated count (bad segment boundary, stale commit length) must
        // never ask the editor to delete more than really sits behind the caret. Ask for twice as
        // many UTF-16 units as code points so a surrogate pair at the window edge is not cut.
        val window = (count * 2).coerceAtMost(4_096)
        val available = ic.getTextBeforeCursor(window, 0)
            ?.let { DeleteBeforeCursorPlanner.codePointCount(it.toString()) }
        val safeCount = if (available == null) count else count.coerceAtMost(available)
        if (safeCount <= 0) return false
        // 三.4: graded deletes, undo and the sentence delete all land here, so one hook covers them.
        learning.noteDeletedAfterCommitIfRecent()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            ic.deleteSurroundingTextInCodePoints(safeCount, 0)
        } else {
            ic.deleteSurroundingText(safeCount, 0)
        }
        // A surrounding-text delete rewrites the editor behind the IME's back; any preedit render
        // queued before it would paint a caret/composition that no longer exists.
        PreeditLifecycle.onSelectionChanged()
        return true
    }

    /** Graded backspace: delete the previous word (for Chinese, the previous word segment). */
    fun deleteWordBeforeCursor(): Boolean {
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(DeleteBeforeCursorPlanner.WORD_WINDOW_CHARS, 0)
            ?.toString().orEmpty()
        if (before.isEmpty()) return false
        val boundary = java.text.BreakIterator.getWordInstance().run {
            setText(before)
            preceding(before.length)
        }
        // `preceding()` is DONE (-1) for some emoji/punctuation-only runs; the planner degrades
        // that to a single character instead of the whole 64-char window.
        return deleteBeforeCursor(DeleteBeforeCursorPlanner.wordDeleteCount(before, boundary))
    }

    /**
     * G35: word delete for the accelerating long-press repeat.
     *
     * Returns false when a direct editor-side word delete would be wrong or is forbidden:
     * - a pinyin composition is live — the engine's own backspace must consume the buffer first;
     * - the U5 long-press undo already ran for this press — its leftover repeats must not delete.
     *
     * Callers fall back to the ordinary engine backspace when this returns false.
     */
    fun deleteWordBeforeCursorForRepeat(): Boolean {
        if (undoJustRanForPress || composingText.isNotEmpty()) return false
        return deleteWordBeforeCursor()
    }

    /** Graded backspace: delete the previous sentence. */
    fun deleteSentenceBeforeCursor(): Boolean {
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(DeleteBeforeCursorPlanner.SENTENCE_WINDOW_CHARS, 0)
            ?.toString().orEmpty()
        if (before.isEmpty()) return false
        val boundary = java.text.BreakIterator.getSentenceInstance().run {
            setText(before)
            preceding(before.length)
        }
        return deleteBeforeCursor(DeleteBeforeCursorPlanner.sentenceDeleteCount(before, boundary))
    }

    /** Gesture or bound undo only at the original caret with the complete commit still present. */
    fun undoLastCommit(): Boolean {
        val ic = currentInputConnection ?: return false
        val caret = selection.latest
        if (draftComposing() || pendingPartialText.isNotEmpty() || caret.start < 0 ||
            caret.start != caret.end || !ic.getSelectedText(0).isNullOrEmpty()) return false
        val text = commitHistory.popMatching(caret.start) { ic.getTextBeforeCursor(it, 0) } ?: return false
        // The verified window uses UTF-16 units, but the delete count must be code points
        // so a commit ending in an emoji does not leave half a surrogate pair behind.
        val next = caret.start - text.length
        val deleted = selection.predictIfAccepted(next, next) {
            deleteBeforeCursor(DeleteBeforeCursorPlanner.codePointCount(text))
        }
        // U5: the two-finger undo already took this run back; do not let a later long-press
        // backspace "undo" the text that now sits behind the caret instead.
        if (deleted) invalidateCommitRecovery()
        return deleted
    }

    private val commitHistory = EditorCommitHistory()

    private fun handleReturnKey() {
        // 拼音方案允许直接打大写字母（如 E、KFC），这类组合不会被引擎当作候选上屏。
        // 若此时直接执行“输出/发送”动作，组合内容会丢字，宿主还可能顺势收起输入法。
        // 先把它当作普通文本上屏，用户再按一次输出键即可。
        val pending = composingText.toString()
        if (pending.isNotEmpty()) {
            commitText(pending)
            return
        }
        currentInputEditorInfo.run {
            if (inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                return
            }
            if (imeOptions.hasFlag(EditorInfo.IME_FLAG_NO_ENTER_ACTION)) {
                commitText("\n")
                return
            }
            if (actionLabel?.isNotEmpty() == true && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
                currentInputConnection.performEditorAction(actionId)
                return
            }
            when (val action = imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_UNSPECIFIED,
                EditorInfo.IME_ACTION_NONE -> commitText("\n")
                else -> currentInputConnection.performEditorAction(action)
            }
        }
    }

    internal fun acceptsInputEvent(event: FcitxEvent<*>): Boolean = when (event) {
        is FcitxEvent.CommitStringEvent, is FcitxEvent.KeyEvent,
        is FcitxEvent.DeleteSurroundingEvent -> NativeInputOwnership.accepts(
            event, inputOwnerToken, inputSessionId, currentInputConnection)
        // Presentation state belongs to one editor only. The native queue can deliver these after
        // the editor went away; showing them would paint editor A's preedit/candidates over B.
        is FcitxEvent.ClientPreeditEvent, is FcitxEvent.InputPanelEvent,
        is FcitxEvent.CandidateListEvent, is FcitxEvent.PagedCandidateEvent ->
            editorActive && NativeInputOwnership.accepts(
                event, inputOwnerToken, inputSessionId, currentInputConnection)
        else -> true
    }


    internal suspend fun withdrawNativeLearning(epoch: String, ids: LongArray, revision: Long): Int =
        fcitx.runOnReady { withdrawLearning(epoch, ids, revision) }
    private val learningEvidence = org.fcitx.fcitx5.android.input.learning.LearningEvidenceObserver(this)

    /**
     * 26 键「部分提交」时，引擎的 selectCandidate 只推进 preedit、不发 CommitString 事件，
     * 已选的字就丢了。这里先把选中的字暂存，等下一次真正落屏时并进 payload。
     */
    @Volatile
    private var pendingPartialText: String = ""

    /** 引擎最近一次 InputPanelEvent 的 preedit，补落屏时用它判断还剩多少拼音要重新落座。 */
    @Volatile
    private var latestPanelPreedit: String = ""

    /**
     * 同一次组合中由 [flushPendingPartialText] 分次落屏的完整前缀。libime 下一次上屏仍把这段已落屏的字夹在
     * CommitString 里（真机：补落屏「成」后再选「龙」收到「成龙」），落屏前按前缀剥掉，
     * 否则输入框里会出现「成成龙」。
     */
    @Volatile
    private var flushedPartialPrefix: String = ""

    /** 部分提交暂存字的补落屏计时器（停顿 [PENDING_PARTIAL_FLUSH_MS] 后触发）。 */
    private val partialFlushHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val partialFlushTask = Runnable { flushPendingPartialText("pause") }

    /** Repair only the active partial selection and never reinsert a prefix into a new editor. */
    internal fun repairPartialOnset(prefix: String, panel: String, corrected: String) {
        val owner = inputSessionId
        val epoch = keyDispatchEpoch
        val revision = directEditGeneration
        val connection = currentInputConnection ?: return
        partialFlushHandler.post {
            if (owner != inputSessionId || epoch != keyDispatchEpoch || revision != directEditGeneration ||
                connection !== currentInputConnection || !isInputViewShown || !editorActive ||
                pendingPartialText != prefix || latestPanelPreedit.trim() != panel ||
                !corrected.all { it in 'a'..'z' }) return@post
            if (flushPendingPartialText("dictionary-boundary", prefix + corrected)) {
                flushedPartialPrefix = ""
                resyncEngineRemainder(corrected)
            }
        }
    }

    internal fun stashPendingPartialText(text: String) {
        if (text.isEmpty()) return
        pendingPartialText += text
        // 用户可能选完一个字就停手：停顿/失焦/切布局都要补一次落屏，不能等到下一次提交。
        partialFlushHandler.removeCallbacks(partialFlushTask)
        partialFlushHandler.postDelayed(partialFlushTask, PENDING_PARTIAL_FLUSH_MS)
    }

    /**
     * 把部分提交暂存的字立即写进宿主（停顿 [PENDING_PARTIAL_FLUSH_MS]、失焦、切布局）。
     *
     * 26 键选候选时引擎只推进 preedit、不发 CommitString，暂存字原先只在下一次落屏时并进
     * payload；用户只选一个字就停手时，这个字既不在输入框里、也不在下一次提交里，看起来就是
     * 「选了没反应」。这里补一次落屏：先清掉宿主上的旧 composition，写入已选字，再把引擎仍
     * 握着的剩余拼音重新落座，用户还能接着选后面的音节。
     */
    internal fun flushPendingPartialText(reason: String, panel: String = latestPanelPreedit): Boolean {
        partialFlushHandler.removeCallbacks(partialFlushTask)
        val pending = takePendingPartialText()
        if (pending.isEmpty()) return false
        val ic = currentInputConnection
        if (ic == null) {
            pendingPartialText = pending
            Timber.w("partial flush skipped (%s): no input connection", reason)
            return false
        }
        // 引擎部分提交后把已落屏的字也夹在 preedit 里（真机：选「成」后 preedit=成long），
        // 直接落座会把「成」重复写进输入框，所以只取最后一个汉字之后的拼音尾巴。
        val tail = CommitRemainderPlanner.afterLastHanzi(panel)
        val remainder = if (tail != panel) {
            tail
        } else {
            org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner.plan(panel, pending).remainder
        }
        val hostComposing = composing.isNotEmpty() && composingText.length > 0
        val start = if (hostComposing) composing.start else selection.current.start
        val written = runCatching {
            ic.beginBatchEdit()
            try {
                if (hostComposing) ic.setComposingText("", 1)
                ic.commitText(pending, 1)
                val afterChar = start + pending.length
                if (remainder.isEmpty()) {
                    ic.setComposingText("", 1)
                    ic.finishComposingText()
                } else {
                    ic.setComposingText(remainder, 1)
                }
                afterChar
            } finally {
                ic.endBatchEdit()
            }
        }.getOrNull()
        if (written == null) {
            pendingPartialText = pending + pendingPartialText
            Timber.w("partial flush failed (%s)", reason)
            return false
        }
        composing.clear()
        if (remainder.isEmpty()) {
            composingText = FormattedText.Empty
            seatedRemainderStart = -1
            seatedRemainderText = ""
            selection.predict(written)
            PreeditLifecycle.commit(listOf(pending))
            resetEnginePreedit("partial-flush-$reason")
        } else {
            composing.update(written, written + remainder.length)
            composingText = FormattedText(
                arrayOf(remainder),
                intArrayOf(TextFormatFlag.HighLight.flag),
                remainder.length
            )
            seatedRemainderStart = written
            seatedRemainderText = remainder
            seatedRemainderKeyEpoch = keyDispatchEpoch
            PreeditLifecycle.markSeatedRemainder(remainder)
            PreeditLifecycle.onCompositionApplied(remainder)
            selection.predict(written + remainder.length)
        }
        flushedPartialPrefix = CommitRemainderPlanner.writtenPrefix(
            flushedPartialPrefix, pending, panel, remainder
        )
        Timber.d("partial flush reason=%s written=%d remaining=%d", reason, pending.length, remainder.length)
        return true
    }

    @Volatile private var recovery: PinyinRecovery? = null

    private fun canRecoverPinyin() = !englishKeyboardActive && translator == null && editorActive &&
        isInputViewShown && !prefs.internal.nineKeyKeyboard.getValue() &&
        PasswordFieldPolicy.allowsLearning(currentInputEditorInfo) &&
        org.fcitx.fcitx5.android.input.candidates.EnglishHabit.permitted(true, true, currentInputEditorInfo?.inputType) &&
        composing.isEmpty() && pendingPartialText.isEmpty() && NineKeyLocalCandidates.preedit() == null

    /** Verify the exact range twice. Never delete or synthesize DEL if the editor refuses the edit. */
    private fun reopenCandidate(ticket: PinyinRecovery, ic: InputConnection): Boolean {
        fun owned() = ticket.owns(currentInputConnection, inputSessionId, directEditGeneration,
            keyDispatchEpoch, SystemClock.elapsedRealtime()) && canRecoverPinyin() && !PreeditLifecycle.isComposing
        fun matches(selected: Boolean): Boolean {
            val request = android.view.inputmethod.ExtractedTextRequest().apply {
                hintMaxChars = 2048
                flags = InputConnection.GET_TEXT_WITH_STYLES
            }
            val state = ic.getExtractedText(request, 0) ?: return false
            val value = state.text ?: return false
            if (value is android.text.Spanned && value.getSpans(0, value.length, Any::class.java)
                    .any { value.getSpanFlags(it) and android.text.Spanned.SPAN_COMPOSING != 0 }) return false
            return state.startOffset == 0 && state.partialStartOffset == -1 && state.partialEndOffset == -1 &&
                ticket.matches(value, state.selectionStart, state.selectionEnd, selected) && owned()
        }
        val start = ticket.start
        val end = ticket.end
        if (!owned() || ic !== ticket.connection || selection.latest.start != end || selection.latest.end != end ||
            !matches(false)) return false
        if (!selection.predictIfAccepted(start, end) { ic.setSelection(start, end) }) return false
        if (!matches(true)) return false
        val target = start + ticket.code.length
        if (!selection.predictIfAccepted(target, target) { ic.setComposingText(ticket.code, 1) }) {
            if (matches(true)) selection.predictIfAccepted(end, end) { ic.setSelection(end, end) }
            return false
        }
        if (ic.getTextBeforeCursor(ticket.code.length, 0)?.toString() != ticket.code || !owned()) return false
        commitHistory.discardIfLast(ticket.word)
        CommittedCandidateFilter.clear()
        learning.noteDeletedAfterCommitIfRecent()
        recordSeatedSpelling(start, ticket.code)
        return true
    }

    /** Backspace edits the remaining spelling once the selected text has been written to the editor. */
    internal suspend fun backspacePartialRemainder(
        engine: FcitxAPI,
        owner: Long,
        connection: InputConnection,
    ): Boolean {
        val preedit = engine.inputPanelCached.preedit
        val raw = preedit.toString()
        val ticket = recovery
        if (ticket != null && raw.isEmpty() && engine.clientPreeditCached.toString().isEmpty() &&
            engine.inputMethodEntryCached.uniqueName == "pinyin" &&
            ticket.owns(connection, owner, directEditGeneration, keyDispatchEpoch, SystemClock.elapsedRealtime())) {
            val reopened = withContext(Dispatchers.Main.immediate) {
                if (ticket !== recovery) return@withContext false
                recovery = null
                runCatching { reopenCandidate(ticket, connection) }.getOrDefault(false)
            }
            if (reopened && owner == inputSessionId && connection === currentInputConnection &&
                ticket.movement == directEditGeneration && keyDispatchEpoch == ticket.epoch + 3) {
                engine.replaceEngineRemainder(ticket.code)
            }
            // This tap was reserved for recovery. Failure must never turn into deletion.
            return true
        }
        val uncommitted = CommitRemainderPlanner.afterLastHanzi(raw)
        // Ordinary engine-owned preedit needs neither a partial flush nor an editor rewrite.
        if (raw == uncommitted && seatedRemainderText.isEmpty()) return false
        val tail = uncommitted.filterNot(Char::isWhitespace)
        if (tail.isEmpty() || tail.any { it !in 'a'..'z' && it != '\'' } ||
            (preedit.cursor >= 0 && preedit.cursor != raw.length)
        ) return false

        val remainder = tail.dropLast(1).trimEnd('\'')
        val updated = withContext(Dispatchers.Main.immediate) {
            if (owner != inputSessionId || connection !== currentInputConnection) return@withContext false
            if (raw != uncommitted && pendingPartialText.isNotEmpty()) {
                flushPendingPartialText("backspace", raw)
            }
            if (seatedRemainderText.isEmpty() || composingText.toString() != seatedRemainderText ||
                selection.latest.start != composing.end || selection.latest.end != composing.end
            ) return@withContext false

            val text = if (remainder.isEmpty()) FormattedText.Empty else FormattedText(
                arrayOf(remainder), intArrayOf(TextFormatFlag.HighLight.flag), remainder.length,
            )
            updateComposingText(text)
            seatedRemainderText = remainder
            seatedRemainderKeyEpoch = keyDispatchEpoch
            PreeditLifecycle.markSeatedRemainder(remainder)
            if (remainder.isEmpty()) seatedRemainderStart = -1
            flushedPartialPrefix = ""
            true
        }
        if (!updated) return false
        if (owner == inputSessionId && connection === currentInputConnection) {
            engine.replaceEngineRemainder(remainder)
        }
        return true
    }

    private fun takePendingPartialText(): String {
        partialFlushHandler.removeCallbacks(partialFlushTask)
        val pending = pendingPartialText
        pendingPartialText = ""
        return pending
    }

    /**
     * U5：长按退格刚执行过撤销。同一次按压残留的 Repeat 退格事件一律不再删字，
     * 直到退格键抬起或下一次按下（[resetUndoCommitGuard]）。
     */
    private var undoJustRanForPress = false

    /**
     * 三.4: the code the current candidate session was typed with. Nine-key chips carry digits,
     * 26-key carries the merged pinyin; both come from local state, so this never blocks the main
     * thread on an engine round trip.
     */
    private fun currentSessionCode(): String {
        NineKeyLocalCandidates.code()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return composingText.toString().replace(" ", "").trim()
    }

    private val learning by lazy {
        org.fcitx.fcitx5.android.input.learning.EditorLearningSession(
            applicationContext, lifecycleScope, { currentInputEditorInfo }, ::currentSessionCode
        )
    }

    /** C2 bounded read-back; partial windows, selections and ambiguous composition are rejected. */
    internal fun learningEvidenceSnapshot(stripComposition: Boolean): org.fcitx.fcitx5.android.data.learning.CorrectionLearning.Snapshot? {
        val connection = currentInputConnection ?: return null
        return try {
            val request = android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = 2048; hintMaxLines = 16 }
            val extracted = connection.getExtractedText(request, 0) ?: return null
            val value = extracted.text ?: return null
            if (extracted.partialStartOffset != -1 || extracted.partialEndOffset != -1 ||
                extracted.startOffset < 0 || value.length > 2048 || extracted.selectionStart != extracted.selectionEnd) return null
            var text = value.toString()
            var cursor = extracted.selectionStart
            if (composing.isNotEmpty()) {
                if (!stripComposition) return null
                val start = composing.start - extracted.startOffset
                val end = composing.end - extracted.startOffset
                if (start < 0 || end < start || end > text.length || cursor !in start..end) return null
                text = text.removeRange(start, end); cursor = start
            } else if (value is android.text.Spanned && value.getSpans(0, value.length, Any::class.java)
                    .any { value.getSpanFlags(it) and android.text.Spanned.SPAN_COMPOSING != 0 }) return null
            if (cursor !in 0..text.length || connection !== currentInputConnection) return null
            org.fcitx.fcitx5.android.data.learning.CorrectionLearning.Snapshot(text, extracted.startOffset, cursor)
        } catch (_: Exception) { null }
    }

    /** Refuse ambiguous editors; extracted selection coordinates are relative to startOffset. */
    /** The stored three-way mode decides whether a given automatic path may edit text. */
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

    /** Drop the engine's composition before committing text selected from the local keyboard. */
    internal fun commitLocalCandidate(text: String, remainingDigits: String? = null) {
        val owner = inputSessionId
        val movement = directEditGeneration
        val connection = currentInputConnection ?: return
        fun stillOwnsEditor() = StaleEditGuard.allows(
            owner, inputSessionId, connection, currentInputConnection,
            movement, directEditGeneration, true
        )
        postFcitxJob {
            if (!stillOwnsEditor()) return@postFcitxJob
            reset()
            lifecycleScope.launch {
                if (!stillOwnsEditor()) return@launch
                if (remainingDigits == null) commitDirectText(text)
                else commitTextInternal(text, -1, null, localRemainder = remainingDigits)
            }
        }
    }

    /** One entry point for character reactions; the view is still the final motion gate. */
    internal fun characterAction(action: org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action) {
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.playAction(
            action,
            motionAllowed = true,
            reducedMotion = false,
            powerSave = org.fcitx.fcitx5.android.data.theme.ThemeManager.powerSaveMode
        )
    }

    /** Sentence context before a proven live host composition; null means unknown. */
    internal fun readEnglishHabitContext(): String? = EnglishHabitContext.read(
        snapshot = ::editorCompositionSnapshot,
        readBefore = { connection, length ->
            (connection as InputConnection).getTextBeforeCursor(length, 0)
        },
    )

    private fun editorCompositionSnapshot(): EnglishHabitContext.Snapshot {
        val caret = selection.latest
        return EnglishHabitContext.Snapshot(
            connection = currentInputConnection,
            session = inputSessionId,
            editGeneration = directEditGeneration,
            preeditGeneration = PreeditLifecycle.currentGeneration,
            preeditActive = PreeditLifecycle.isComposing,
            selectionStart = caret.start,
            selectionEnd = caret.end,
            compositionStart = composing.start,
            compositionEnd = composing.end,
            composition = if (composing.isNotEmpty()) composingText.toString() else null,
        )
    }

    internal data class ContextualUnitOffer(
        val suffix: String,
        val editor: EnglishHabitContext.Snapshot,
        val dispatched: Long,
        val unit: UnitConversionSuggestions.ContextualUnit,
    )

    internal fun contextualUnitOffer(suffix: String): ContextualUnitOffer? {
        if (suffix.length !in 1..3 || !UnitConversionSuggestions.knownUnit(suffix) ||
            !editorActive || !isInputViewShown || !ArithmeticEditorPolicy.allows(currentInputEditorInfo?.inputType) ||
            NineKeyLocalCandidates.preedit() != null) return null
        val editor = editorCompositionSnapshot()
        if (editor.connection == null || editor.selectionStart <= 0 ||
            editor.selectionStart != editor.selectionEnd ||
            (editor.composition != null && editor.composition != suffix)) return null
        val dispatched = keyDispatchEpoch
        val before = runCatching {
            EnglishHabitContext.readBounded(
                snapshot = ::editorCompositionSnapshot,
                readBefore = { connection, length ->
                    if (length == 0) "" else (connection as InputConnection).getTextBeforeCursor(length, 0)
                },
                maxContext = UnitConversionSuggestions.ADJACENT_CONTEXT_LIMIT,
                allowPreviewOnly = true,
            )
        }.getOrNull() ?: return null
        if (keyDispatchEpoch != dispatched || editor != editorCompositionSnapshot() ||
            editor.connection !== currentInputConnection) return null
        val unit = UnitConversionSuggestions.contextualUnit(before, suffix) ?: return null
        return ContextualUnitOffer(suffix, editor, dispatched, unit)
    }

    internal fun commitContextualUnitOffer(offer: ContextualUnitOffer): Boolean {
        val confirmed = contextualUnitOffer(offer.suffix) ?: return false
        if (offer != confirmed || offer.editor.connection !== confirmed.editor.connection) return false
        // The number has already been committed. Only the live unit suffix is replaced.
        commitText(offer.unit.replacement)
        discardEngineComposition("unit-suffix")
        return true
    }

    internal fun arithmeticInputEpoch(): Long = ArithmeticCommittedSuggestions.epoch()

    internal fun traceArithmeticOffer(stage: () -> String) {
        if (BuildConfig.DEBUG && currentInputEditorInfo?.packageName == "org.fcitx.v058fixture") {
            android.util.Log.i("G58Probe", stage())
        }
    }

    internal fun currentArithmeticOffer(): ArithmeticCommittedOffer.Offer? {
        val connection = currentInputConnection ?: return null
        val caret = selection.latest
        if (!editorActive || !isInputViewShown || !ArithmeticEditorPolicy.allows(currentInputEditorInfo?.inputType) ||
            composing.isNotEmpty() || PreeditLifecycle.isComposing || NineKeyLocalCandidates.preedit() != null ||
            caret.start != caret.end) return null
        return ArithmeticCommittedSuggestions.current(
            ArithmeticCommittedOffer.Snapshot(inputSessionId, connection, directEditGeneration, caret.start))
    }

    internal fun commitArithmeticOffer(offer: ArithmeticCommittedOffer.Offer): Boolean {
        if (currentArithmeticOffer() !== offer) return false
        val connection = currentInputConnection ?: return false
        val suffix = runCatching { connection.getTextBeforeCursor(offer.suffix.length, 0)?.toString() }.getOrNull()
        if (suffix != offer.suffix || currentArithmeticOffer() !== offer) return false
        val caret = selection.latest
        val snapshot = ArithmeticCommittedOffer.Snapshot(inputSessionId, connection, directEditGeneration, caret.start)
        if (!ArithmeticCommittedSuggestions.consume(offer, snapshot)) return false
        commitDirectText(offer.result)
        return true
    }

    fun commitText(rawText0: String, cursor: Int = -1, arithmeticToken: Long? = null) {
        commitTextInternal(rawText0, cursor, arithmeticToken)
    }

    /** A verified full-code selection consumes the misspelling too, including leftover letters. */
    internal fun commitWholeReading(text: String) {
        commitTextInternal(text, -1, null, CommitRemainderPlanner.Plan.finish("whole-reading"))
    }

    // The Latin engine may emit the old composing word again when Escape resets it.
    private data class EnglishEcho(val raw: String, val session: Long, val epoch: Long, val deadline: Long)
    private var englishEcho: EnglishEcho? = null

    internal fun commitEnglishContraction(raw: String, text: String) {
        if (raw != appliedHostComposition() || !englishKeyboardActive) return
        commitWholeReading(text)
        englishEcho = EnglishEcho(raw, inputSessionId, keyDispatchEpoch, android.os.SystemClock.uptimeMillis() + 600)
        discardEngineComposition("english-contraction")
    }

    private fun commitTextInternal(
        rawText0: String,
        cursor: Int,
        arithmeticToken: Long?,
        verifiedRemainder: CommitRemainderPlanner.Plan? = null,
        nativeCandidate: Boolean = false,
        fromEngine: Boolean = false,
        localRemainder: String? = null,
    ) {
        recovery = null
        val dispatch = keyDispatchEpoch
        // 上一轮补落屏的首字已经进了输入框，引擎这一轮很可能又把它夹在 payload 里；先剥掉，
        // 否则会重复成「成成龙」。剥离后为空说明这条只是回声，直接返回。
        val incoming = if (fromEngine && flushedPartialPrefix.isNotEmpty() && rawText0.startsWith(flushedPartialPrefix)) {
            val stripped = rawText0.removePrefix(flushedPartialPrefix)
            flushedPartialPrefix = ""
            if (stripped.isEmpty() && cursor < 0) return
            stripped
        } else {
            flushedPartialPrefix = ""
            rawText0
        }
        // 部分提交暂存的首字要在下一次任何落屏（引擎事件或候选窗直提）时一起送进宿主。
        val pending = takePendingPartialText()
        // Before the pause timer fires libime may return the entire composition, including
        // the selected prefix. A local pick is a suffix, even when it repeats the same Hanzi.
        val rawText = CommitRemainderPlanner.mergePending(pending, incoming, fromEngine)
        // libime can hand us a bare ESC right after an explicit `sendKey(Escape)` reset (the last
        // preedit-trace in a user bundle showed exactly `committed="\u001b"`). Committing a control
        // character leaves invisible junk in the editor and breaks the host's own backspace and
        // selection handling, so C0 controls never reach the input connection.
        val controlFree = rawText.filterNot { it < ' ' && it != '\n' && it != '\t' }
        if (controlFree.isEmpty()) return
        if (arithmeticToken == null) ArithmeticCommittedSuggestions.inputDispatched()
        // 首次打字延迟 trace：第一次真正上屏（首键 → 候选 → 上屏 的最后一段）。
        StartupTrace.markOnce("ime.firstCommit")
        // Honor the same user switch as English candidate handling, and never rewrite secrets,
        // addresses or fields that request no suggestions. Unknown cursor context keeps the text.
        val habit = org.fcitx.fcitx5.android.input.candidates.EnglishHabit
        val inputType = currentInputEditorInfo?.inputType
        val habitsEnabled = englishKeyboardActive && runCatching { habit.enabled(this) }.getOrDefault(false)
        val habitText = habit.applyIfPermitted(controlFree, inputType, englishKeyboardActive, habitsEnabled) {
            readEnglishHabitContext()
        }
        val text = habitText
        learningEvidence.directCommit()
        val ic = currentInputConnection ?: return
        val plan = LatinPreeditNormalizer.commitPlan(
            text = text,
            cursor = cursor,
            hasComposition = composing.isNotEmpty(),
            composingText = composingText.toString(),
            nineKeyLocalPreedit = NineKeyLocalCandidates.preedit() != null
        )
        val payload = plan.payload
        val payloadCursor = plan.payloadCursor
        val arithmeticCaret = selection.latest
        val arithmeticStart = arithmeticCaret.start
        val arithmeticOwner = inputSessionId
        val arithmeticMovement = directEditGeneration
        val arithmeticEligible = arithmeticToken != null && arithmeticToken == ArithmeticCommittedSuggestions.epoch() &&
            editorActive && isInputViewShown && payload == "=" && payloadCursor == -1 && ArithmeticEditorPolicy.allows(currentInputEditorInfo?.inputType) &&
            composing.isEmpty() && !PreeditLifecycle.isComposing && NineKeyLocalCandidates.preedit() == null &&
            arithmeticCaret.start == arithmeticCaret.end && arithmeticCaret.start >= 0
        if (rawText0 == "=" || arithmeticToken != null) traceArithmeticOffer {
            "plan token=$arithmeticToken epoch=${ArithmeticCommittedSuggestions.epoch()} eligible=$arithmeticEligible " +
                "visible=$isInputViewShown editing=$editorActive cursor=${arithmeticCaret.start}/${arithmeticCaret.end} " +
                "payloadCursor=$payloadCursor explicitEqual=${payload == "="} acceptsType=${ArithmeticEditorPolicy.allows(currentInputEditorInfo?.inputType)} " +
                "composing=${composing.isNotEmpty() || PreeditLifecycle.isComposing || NineKeyLocalCandidates.preedit() != null}"
        }
        // when composing text equals commit content, finish composing text as-is
        val committedComposition = composingText.toString()
        // 三.4: the candidate-session code, captured before any branch resets the composition.
        val learningCode = currentSessionCode()
        // Spellings that must never be painted again once this commit lands: the composition we
        // are about to replace plus whatever the keyboard itself was showing (nine-key letters).
        // The local keyboard can publish the next syllables before the asynchronous
        // reset finishes. They belong to the remainder, never to the committed prefix.
        val keepLocal = !localRemainder.isNullOrEmpty() && localRemainder == NineKeyLocalCandidates.code() &&
            NineKeyLocalCandidates.hasLocalChips() && NineKeyLocalCandidates.preview() != null
        val localPreeditBefore = if (keepLocal) null else NineKeyLocalCandidates.preedit()
        val enginePreeditBefore = org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle.lastShownPreedit
        // 唯一出口记账：本函数是所有文本落屏路径（引擎 CommitStringEvent、候选、符号页
        // CommitAction、commitDirectText 包装）的汇合点，payload 就是真正进编辑器的文本。
        // `@` 之后要弹邮箱后缀，提交任何其它字符则立刻收起，所以只需要看最后一字符。
        org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.noteCommitted(
            payload,
            // G85：26 键的 `@` 是立即上屏的，本地部分的字母是逐字上屏的、不在这次 payload 里
            // （`zhang` 早就落屏了，这次只落 `@`）。把落屏前光标前的文本一并交出去，状态机
            // 只取末尾那串小写字母，用来给「本地部分补全」chip 找输入。
            runCatching { ic.getTextBeforeCursor(64, 0)?.toString() }.getOrNull()
        )
        if (payload.isEmpty()) {
            // P0-2: never hand "" to InputConnection.commitText(). WeChat/QQ read an empty commit
            // as "replace the whole composing region", so a rapid candidate tap (no preedit, no
            // selection) could erase the text around the caret. Close the composition instead, and
            // clear any composing span first so libime's letters are not committed verbatim.
            closeHostComposition(ic)
            // An empty commit still ends the candidate session: drop the keyboard preview,
            // otherwise the nine-key letters stay above the strip with no composition behind them.
            NineKeyLocalCandidates.setPreedit(null)
            NineKeyLocalCandidates.setSegmentationPreview(null)
            resetComposingState()
            PreeditLifecycle.commit(listOf(committedComposition, localPreeditBefore))
            resetEnginePreedit("empty-payload")
            PreeditTrace.commit(
                committed = "",
                preeditBefore = committedComposition,
                previewAfter = NineKeyLocalCandidates.preedit()
            )
            return
        }
        // committed text should replace composing (if any), replace selected range (if any),
        // or simply prepend before cursor
        // 部分提交的替换起点不再无条件信任 composing.start：宿主真实光标落在适配层认为的
        // composing 区间之外时（resync 之后区间过期），退回按真实光标插入，避免把已经上屏的
        // 汉字连同剩余的拼音 remainder 一起替换掉（v0.5.8「陈隆只出隆」）。
        val trackedRemainderStart =
            if (seatedRemainderText.isNotEmpty() && seatedRemainderText == committedComposition) {
                seatedRemainderStart
            } else {
                -1
            }
        val commitRange = PartialCommitRange.resolve(
            composingStart = composing.start,
            composingLength = composingText.length,
            hasComposition = composing.isNotEmpty(),
            selectionLatestStart = selection.latest.start,
            trackedRemainderStart = trackedRemainderStart,
            trackedRemainder = seatedRemainderText,
            committedComposition = committedComposition
        )
        val start = commitRange.start
        commitHistory.record(this, payload, start, currentInputEditorInfo, inputSessionId, directEditGeneration, ic)
        val hostHasComposition = committedComposition.isNotEmpty() && runCatching {
            ic.getTextBeforeCursor(committedComposition.length, 0)?.toString() == committedComposition
        }.getOrDefault(false)
        val skipHostWrite = plan.finishComposing && hostHasComposition
        val committedSpellings = if (plan.finishComposing) {
            listOf(
                LatinPreeditNormalizer.mergeComposition(committedComposition),
                localPreeditBefore,
                NineKeyLocalCandidates.takeCommitLetters()
            )
        } else {
            listOf(committedComposition)
        }
        // Task A: 26-key partial commit. Choosing 候选 out of `houxuanshuchu` commits the word but
        // must leave `shuchu` composed, otherwise the engine keeps ranking the whole string and the
        // strip/expanded list offer 候选输出/候选数出. A cursor-carrying commit (rare, translation
        // drafts) keeps the old "close everything" behaviour.
        // 「需要落屏」的统一判定：finishComposing 只说明适配层认为 composition 已经是这段
        // 文本，但宿主不一定真的拿到了它——26 键点候选时 composition 常只存在于键盘内部。
        // 读一次宿主再决定：宿主已有 → 只收尾；宿主没有 → 必须 commitText，否则这次上屏会丢
        // （v0.5.8「先选首字再选次字，输入框只剩末字」的根因）。
        val remainderPlan = if (payloadCursor == -1 && !skipHostWrite) {
            verifiedRemainder ?: CommitRemainderPlanner.plan(committedComposition, payload)
        } else {
            CommitRemainderPlanner.Plan.finish(if (skipHostWrite) "finish-composing" else "cursor")
        }
        if (plan.finishComposing) {
            commitPreeditGuard.recordAll(committedSpellings)
        } else {
            commitPreeditGuard.record(LatinPreeditNormalizer.mergeComposition(committedComposition))
        }
        if (!keepLocal) {
            NineKeyLocalCandidates.setPreedit(null)
            NineKeyLocalCandidates.setSegmentationPreview(null)
        }
        resetComposingState()
        // Close the composition (and arm the echo of the committed spelling) *before* the host
        // writes: a re-seat done earlier would be invalidated by this transition.
        PreeditLifecycle.commit(committedSpellings)
        var confirmedWord = ""
        if (skipHostWrite) {
            val target = start + (if (payloadCursor == -1) payload.length else payloadCursor)
            ic.withBatchEdit {
                if (selection.current.start != target) {
                    selection.predict(target)
                    ic.setSelection(target, target)
                }
                FinishCommittedHostComposition.finish(ic)
            }
            resetEnginePreedit("finish-composing")
            if (payloadCursor == -1 && committedComposition == payload) confirmedWord = payload
        } else if (payloadCursor == -1) {
            selection.predict(start + payload.length)
            val hostAccepted = ic.commitText(payload, 1)
            if (hostAccepted && !remainderPlan.reseat) confirmedWord = payload
            if (remainderPlan.reseat && (verifiedRemainder == null || hostAccepted)) {
                seatRemainder(ic, start + payload.length, remainderPlan)
                resyncEngineRemainder(remainderPlan.remainder)
            } else {
                closeHostComposition(ic)
                // Nothing is left to type: libime still owns `committedComposition` unless it is
                // reset here, and it would repaint that preedit on the next frame — the classic
                // "pinyin stays in the strip after the word was committed" residue.
                resetEnginePreedit("partial-commit")
            }
            if (arithmeticToken != null) traceArithmeticOffer {
                "host accepted=$hostAccepted start=$start expected=$arithmeticStart " +
                    "caret=${selection.latest.start}/${selection.latest.end} " +
                    "owner=${arithmeticOwner == inputSessionId} sameConnection=${ic === currentInputConnection} " +
                    "sameMovement=${arithmeticMovement == directEditGeneration} currentEpoch=${ArithmeticCommittedSuggestions.epoch()}"
            }
            if (arithmeticEligible && hostAccepted && start == arithmeticStart &&
                arithmeticToken == ArithmeticCommittedSuggestions.epoch() && arithmeticOwner == inputSessionId &&
                arithmeticMovement == directEditGeneration && ic === currentInputConnection &&
                selection.latest.start == start + 1 && selection.latest.end == start + 1) {
                val before = runCatching {
                    ic.getTextBeforeCursor(ArithmeticSuggestions.MAX_LENGTH + 2, 0)?.toString()
                }.getOrNull()
                if (arithmeticToken == ArithmeticCommittedSuggestions.epoch() && arithmeticOwner == inputSessionId &&
                    arithmeticMovement == directEditGeneration && ic === currentInputConnection &&
                    selection.latest.start == start + 1 && selection.latest.end == start + 1 &&
                    editorActive && isInputViewShown && ArithmeticEditorPolicy.allows(currentInputEditorInfo?.inputType)) {
                    ArithmeticCommittedSuggestions.publish(
                        ArithmeticCommittedOffer.Snapshot(arithmeticOwner, ic, arithmeticMovement, start + 1),
                        before, accepted = true, safe = true, composing = false, collapsed = true,
                        epoch = requireNotNull(arithmeticToken))
                    traceArithmeticOffer {
                        "publish length=${before?.length} terminalEqual=${before?.endsWith('=')} active=${currentArithmeticOffer() != null}"
                    }
                }
            }
        } else {
            val target = start + payloadCursor
            selection.predict(target)
            ic.withBatchEdit {
                commitText(payload, 1)
                setSelection(target, target)
                closeHostComposition(this)
            }
            resetEnginePreedit("cursor-commit")
        }
        // Clear pending key previews only for the same editor and cursor generation.
        if (ic === currentInputConnection && arithmeticOwner == inputSessionId &&
            arithmeticMovement == directEditGeneration) {
            runCatching { inputView?.onHostCommit() }
                .onFailure { Timber.w(it, "Failed to clear pending key preview") }
        }
        PreeditTrace.commit(payload, committedComposition, NineKeyLocalCandidates.preedit())
        learning.rememberCommittedForLearning(payload, learningCode)
        if (nativeCandidate && confirmedWord == payload && !skipHostWrite && pending.isEmpty() &&
            payload == rawText0 && localPreeditBefore == null && committedComposition.replace(" ", "") == learningCode &&
            arithmeticCaret.start == arithmeticCaret.end && start >= 0 && PinyinRecovery.eligible(payload, learningCode) &&
            canRecoverPinyin() && dispatch == keyDispatchEpoch && ic === currentInputConnection &&
            arithmeticOwner == inputSessionId && arithmeticMovement == directEditGeneration) {
            val snapshot = learningEvidenceSnapshot(false)
            if (snapshot != null && snapshot.offset == 0 && snapshot.cursor == start + payload.length &&
                snapshot.text.regionMatches(start, payload, 0, payload.length)) {
                val ticket = PinyinRecovery(payload, learningCode, start, snapshot.text, ic, inputSessionId,
                    directEditGeneration, dispatch, SystemClock.elapsedRealtime())
                recovery = ticket
                partialFlushHandler.postDelayed({ if (recovery === ticket) recovery = null }, PinyinRecovery.WINDOW_MS)
            }
        }
        inputView?.post { inputView?.refreshEmojiSuggestion() }
    }

    /**
     * Commit finish, one helper so no path can leave a host-side composing span behind.
     *
     * `setComposingText("")` drops the span content first because several hosts (WeChat, QQ,
     * browsers) ignore `finishComposingText` alone and keep painting the old composing text; the
     * finish call is the fallback when the host rejects the empty composing write (or the
     * connection is already gone). Both calls are best-effort: a dead connection must never break
     * the commit that already reached the editor.
     */
    private fun closeHostComposition(ic: InputConnection) {
        try {
            ic.setComposingText("", 1)
        } catch (failure: Throwable) {
            Timber.w(failure, "commit: host rejected setComposingText(\"\"), finishing instead")
        }
        try {
            ic.finishComposingText()
        } catch (failure: Throwable) {
            Timber.w(failure, "commit: finishComposingText failed")
        }
        // 用户报「预览拼音有时整串不见、但候选和上字都正常」：上面两个调用清掉了宿主的
        // composing span，却没有清我们自己记录的上一次 composingText。下次键入若拼出**同一串**
        // 拼音（提交「啊」后再打 a），updateComposingText 走 spanEquals 早退分支，只挪光标、
        // 不再 setComposingText，于是编辑器里始终没有这串拼音——候选条却照常显示汉字。
        // 这里把记录一起复位，让下一次 preedit 必然走「内容变了」分支重新写进宿主。
        composing.clear()
        composingText = FormattedText.Empty
        PreeditLifecycle.onCompositionApplied("")
    }

    /**
     * 让引擎的 preedit 和宿主刚落座的剩余拼音一致。
     *
     * 部分提交只把剩余码写回了宿主（[seatRemainder]），libime 侧仍握着整串 `houxuanshuchu`：
     * 下一次按键会把新字母接在旧串后面，于是候选错位、提交后残留。这里在同一个 fcitx job 里
     * 先 Escape 丢掉整串，再把剩余码重新送进引擎——宿主 composition 不动，视觉上没有额外闪烁，
     * 引擎则从剩余码重新开始（等价于用户手打了一遍剩余拼音）。
     */
    private fun resyncEngineRemainder(remainder: String) {
        if (remainder.isEmpty()) return
        // Only syllable letters may be replayed: a space or apostrophe in the seated form would be
        // read by libime as "select candidate"/separator and commit a half word into the editor,
        // and uppercase would type literal capitals. The host keeps the pretty form; the engine
        // only needs the code.
        val keys = remainder.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.lowercase()
        if (keys.isEmpty()) return
        val epoch = keyDispatchEpoch
        postFcitxJob {
            // 用户已经按下新键：让它接在引擎当前状态后面，绝不能用 Escape 把这一串也清掉。
            if (epoch != keyDispatchEpoch) {
                Timber.d("engine remainder resync skipped: new key arrived")
                return@postFcitxJob
            }
            runCatching {
                replaceEngineRemainder(keys)
            }.onFailure { Timber.w(it, "engine remainder resync failed, length=%d", remainder.length) }
        }
    }

    private suspend fun FcitxAPI.replaceEngineRemainder(keys: String) {
        sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
        for (ch in keys) sendKey(ch)
    }

    /**
     * 告诉 libime 这次输入已经结束。
     *
     * 只关闭宿主的 composing span 不够：引擎自己仍保留 preedit，并会在下一帧把它重新推回来，
     * 这是所有 UI 侧守卫都拦不住的「拼音残留」根因。整词提交、隐藏键盘、结束输入都必须复位输入上下文。
     */
    private fun resetEnginePreedit(reason: String) {
        val epoch = keyDispatchEpoch
        postFcitxJob {
            // 提交/清空之后用户可能已经开始打下一句；此时 Escape+reset 会吞掉刚入队的新键。
            if (epoch != keyDispatchEpoch) {
                Timber.d("engine preedit reset skipped in %s: new key arrived", reason)
                return@postFcitxJob
            }
            runCatching {
                // reset() 会把引擎里剩余的 preedit 提交进编辑器（上游注释明确警告过），所以先发
                // Escape 取消组合、再复位上下文：顺序反了就会把 "houxuan" 直接写进输入框。
                sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                reset()
            }.onFailure { Timber.w(it, "engine preedit reset failed (%s)", reason) }
        }
    }

    /**
     * Discard the engine composition on behalf of a caller that is *not* a native candidate commit
     * (aux chips, nine-key taps). Escape has to go first, otherwise `reset()` commits the leftover
     * preedit into the editor — the "点九键候选把拼音也打进去" residue. Chips used to call a bare
     * `reset()` inside their own job; routing them here keeps the order in exactly one place.
     */
    internal fun discardEngineComposition(reason: String) {
        resetEnginePreedit(reason)
    }

    /**
     * Keep the still-typed pinyin composed after a partial candidate commit.
     *
     * The commit replaced the composing region with the chosen word; writing the remainder back
     * with `setComposingText(remainder, 1)` makes the host — and through its composing-text
     * notification the engine session — continue from the code that is still typed, so the next
     * candidate frame is ranked from `shuchu` instead of `houxuanshuchu`.
     *
     * The engine/panel caches are moved to the remainder in the same step
     * ([PreeditLifecycle.markSeatedRemainder] + `onCompositionApplied`), because the next
     * `InputPanelEvent` may still carry the old whole string for one frame; the seated remainder
     * is the only preedit allowed to paint until the engine answers.
     */
    private fun seatRemainder(ic: InputConnection, start: Int, plan: CommitRemainderPlanner.Plan) {
        val remainder = plan.remainder
        val applied = runCatching { ic.setComposingText(remainder, 1) }.isSuccess
        if (!applied) {
            Timber.w("commit: host rejected remainder setComposingText")
            closeHostComposition(ic)
            return
        }
        recordSeatedSpelling(start, remainder)
        Timber.i("commit: re-seated remainder reason=%s", plan.reason)
    }

    private fun recordSeatedSpelling(start: Int, remainder: String) {
        val end = start + remainder.length
        composing.update(start, end)
        // 自证信息：下一次提交的 composition 若是这串 remainder，替换起点以这里为准。
        seatedRemainderStart = start
        seatedRemainderText = remainder
        seatedRemainderKeyEpoch = keyDispatchEpoch
        composingText = FormattedText(
            arrayOf(remainder),
            intArrayOf(TextFormatFlag.HighLight.flag),
            remainder.length
        )
        selection.predict(end)
        PreeditLifecycle.markSeatedRemainder(remainder)
        PreeditLifecycle.onCompositionApplied(remainder)
        PreeditTrace.previewShown(remainder)
    }

    private val softKeys = SoftKeyEvents(this)
    private fun sendDownKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int = 0) =
        softKeys.send(eventTime, keyEventCode, metaState, KeyEvent.ACTION_DOWN)

    private fun sendUpKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int = 0) =
        softKeys.send(eventTime, keyEventCode, metaState, KeyEvent.ACTION_UP)

    fun deleteSelection() {
        val lastSelection = selection.latest
        if (lastSelection.isEmpty()) return
        selection.predict(lastSelection.start)
        currentInputConnection?.commitText("", 1)
        // The editor content changed under the IME: invalidate the preedit render generation.
        PreeditLifecycle.onSelectionChanged()
    }

    fun applySelectionOffset(offsetStart: Int, offsetEnd: Int = 0) {
        if (offsetStart == offsetEnd) translator?.let {
            it.moveCaret(offsetStart)
            return
        }
        val lastSelection = selection.latest
        currentInputConnection?.also {
            val start = max(lastSelection.start + offsetStart, 0)
            val end = max(lastSelection.end + offsetEnd, 0)
            if (start > end) return
            selection.predict(start, end)
            it.setSelection(start, end)
        }
    }

    fun cancelSelection() {
        val lastSelection = selection.latest
        if (lastSelection.isEmpty()) return
        val end = lastSelection.end
        selection.predict(end)
        currentInputConnection?.setSelection(end, end)
    }

    /** Restore the range owned by a cancelled gesture without touching a newer editor. */
    internal fun restoreGestureSelection(
        owner: Long, movement: Long, connection: InputConnection?, start: Int, end: Int
    ) {
        if (connection == null || connection !== currentInputConnection || owner != inputSessionId ||
            movement != directEditGeneration || start < 0 || end < 0) return
        selection.predictIfAccepted(start, end) { connection.setSelection(start, end) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        UiTiming.measure("ime.configChanged", 16L) {
            val previous = lastConfiguration
            val changes = previous?.diff(newConfig) ?: -1
            val paletteOnly = previous != null && (changes and ActivityInfo.CONFIG_UI_MODE.inv()) == 0
            lastConfiguration = Configuration(newConfig)
            // Android12+ respects input_method.xml configChanges="uiMode".
            // Older IMS implementations always recreate views: bypass only a pure palette change.
            // Geometry, locale, density and font changes retain normal framework handling.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || !paletteOnly) {
                super.onConfigurationChanged(newConfig)
            }
            ThemeManager.onSystemPlatteChange(newConfig)
        }
    }

    private fun ensureLiveInputView() {
        if (inputView == null || inputView?.isDisposed == true) {
            replaceInputView(ThemeManager.activeTheme)
            return
        }
        // 视图还活着：阶段化之前这里本来就不重建，记一行说明按阶段复用了现有视图。
        val phase = layoutLifecycle.phase
        Timber.d("layout.phase skip=$phase->$phase reason=ensureLiveInputView:live")
    }

    override fun onWindowShown() {
        super.onWindowShown()
        inputView?.restoreCandidateSurfaces("ime-window-shown")
        if (WarmVoiceModel.anticipated() && AdaptiveInputPolicy.canPrewarm) {
            lifecycleScope.launch {
                delay(1200)
                if (isInputViewShown && editorActive && AdaptiveInputPolicy.canPrewarm &&
                    checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    !org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow.isPassword(currentInputEditorInfo)) {
                    withContext(Dispatchers.IO) { WarmVoiceModel.anticipate(applicationContext) }
                }
            }
        }
        UiTiming.measure("ime.windowShown", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
            UiTiming.measure("ime.startup.${StartupWorkPolicy.Task.ENSURE_VIEW.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
                ensureLiveInputView()
            }
            // 主题状态决定 activeTheme，也就决定首帧用哪套调色板；视图构造绑定它，
            // 所以这一项必须留在首帧之前（见 StartupWorkPolicy 的风险段）。
            UiTiming.measure("ime.startup.${StartupWorkPolicy.Task.THEME_SYSTEM_STATE.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
                ThemeManager.refreshSystemState()
            }
            try {
                highlightColor = styledColor(android.R.attr.colorAccent).alpha(0.4f)
            } catch (_: Exception) {
                Timber.w("Device does not support android.R.attr.colorAccent which it should have.")
            }
            // 只影响按键音效/触感，不影响第一帧像素：按策略挂到首帧之后。
            deferAfterFirstFrame(StartupWorkPolicy.Task.FEEDBACK_SYSTEM_PREFS) {
                InputFeedbacks.syncSystemPrefs()
            }
            // navbar foreground/background color would reset every time window shows
            // （以前靠 refreshSystemState 无条件 fireChange 顺带 evaluate，现在状态没变就
            //  不再触发主题变更，所以这里显式重算一次，代价只是几个 pref 读取）
            navbarMgr.evaluate(window.window!!)
            navbarMgr.update(window.window!!)
        }
    }


    /**
     * 首帧之后再跑 [block]（[StartupWorkPolicy] 判定为
     * [StartupWorkPolicy.Placement.AFTER_FIRST_FRAME] 的任务）。
     *
     * 挂在 `decorView` 上：键盘窗口此刻已可见，`post` 在下一轮消息循环执行，早于用户
     * 可能按下的第一个键（第一帧必须先画出来才有键）。`decorView` 还没准备好时退回同步
     * 执行——宁可多花一点首帧时间，也不要把「按键反馈」这类状态丢掉。
     */
    private fun deferAfterFirstFrame(task: StartupWorkPolicy.Task, block: () -> Unit) {
        if (!StartupWorkPolicy.canDefer(task)) {
            block()
            return
        }
        val anchor = window?.window?.decorView
        if (anchor == null) {
            block()
            return
        }
        anchor.post {
            UiTiming.measure(
                "ime.startup.deferred.${task.id}",
                StartupWorkPolicy.SEGMENT_BUDGET_MS
            ) { block() }
        }
    }


    override fun onCreateInputView(): View? {
        // G90/G94：框架每次请求新视图（重新 show、编辑目标切换、配置变化后的重启）都会落到
        // 这里，而旧代码无条件 replaceInputViews —— 一次就把 InputView 和 CandidatesView
        // 两个都造一遍（:replaceInputViews）。视图仍然活着、挂在窗口上、并且按当前主题样式
        // 构造时，直接复用，只补上旧路径经 setInputView -> configureInputWindow 做的窗口尺寸重算。
        if (canReuseCurrentViews()) {
            configureInputWindow()
            return null
        }
        replaceInputViews(ThemeManager.activeTheme)
        // We will call `setInputView` by ourselves. This is fine.
        return null
    }

    private fun useCompactTabletWindow(): Boolean =
        resources.configuration.smallestScreenWidthDp >= 600

    private var smallKeyboardSession = -1L
    // A user dock choice wins for the rest of the current editor session.
    private var userDockedThisSession = false
    private var autoFloatingCheckedSession = -1L
    fun tabletSmallKeyboardMode(): Boolean = smallKeyboardSession == editorSession

    fun setTabletSmallKeyboardMode(enabled: Boolean, userInitiated: Boolean = true) {
        if (!useCompactTabletWindow()) return
        if (userInitiated) userDockedThisSession = !enabled
        smallKeyboardSession = if (enabled) editorSession else -1L
        inputView?.setTabletSmallKeyboard(enabled)
        inputView?.refreshSmallKeyboardIndicator()
        configureInputWindow()
    }

    /**
     * A tablet host running in split-screen / freeform often needs the compact floating
     * keyboard instead of the full-width docked one. The IME cannot read the target app's
     * task bounds, so [FloatingAutoWindow] compares the display-area window metrics (or,
     * before API 30, the configuration width) with the tablet's full display. The automatic
     * choice happens once per editor session and never overrides a manual dock.
     */
    private fun maybeAutoFloatForWindowedHost() {
        if (!useCompactTabletWindow()) return
        if (autoFloatingCheckedSession == editorSession) return
        autoFloatingCheckedSession = editorSession
        if (userDockedThisSession || tabletSmallKeyboardMode()) return
        if (!FloatingAutoWindow.isWindowedHost(this)) return
        Timber.d("auto-float over a windowed tablet host")
        setTabletSmallKeyboardMode(true, userInitiated = false)
    }

    override fun setInputView(view: View) {
        super.setInputView(view)
        configureInputWindow(view)
    }

    private fun inputWindowHeight(): Int {
        return if (useCompactTabletWindow() && inputDeviceMgr.isVirtualKeyboard && !tabletSmallKeyboardMode()) ViewGroup.LayoutParams.WRAP_CONTENT
        else ViewGroup.LayoutParams.MATCH_PARENT
    }

    private fun configureInputWindow(view: View? = inputView) {
        val height = inputWindowHeight()
        window.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, height)
        val rootParams = view?.layoutParams
        val updateRoot = rootParams != null && rootParams.height != height
        if (view != null && rootParams != null && updateRoot) {
            rootParams.height = height
            view.layoutParams = rootParams
        }
        decorLocationUpdated = false
        if (::contentView.isInitialized) {
            val inputArea = contentView.findViewById<FrameLayout>(android.R.id.inputArea)
            val areaParams = inputArea.layoutParams
            val updateArea = areaParams != null && areaParams.height != height
            if (areaParams != null && updateArea) {
                areaParams.height = height
                inputArea.layoutParams = areaParams
            }
            if (BuildConfig.DEBUG && currentInputEditorInfo?.packageName == "org.fcitx.v058fixture") {
                FixtureTimingTrace.log("G61Probe", "configureInputWindow rootUpdated=$updateRoot areaUpdated=$updateArea targetHeight=$height")
            }
            contentView.doOnLayout {
                if (!inputDeviceMgr.isVirtualKeyboard && editorActive) {
                    refreshPhysicalCandidateAnchor()
                }
            }
        }
    }

    private var physicalAnchorRefreshPending = false

    private fun refreshPhysicalCandidateAnchor() {
        if (physicalAnchorRefreshPending) return
        physicalAnchorRefreshPending = true
        val session = editorSession
        val connection = currentInputConnection
        contentView.doOnLayout {
            physicalAnchorRefreshPending = false
            if (session == editorSession && connection === currentInputConnection &&
                !inputDeviceMgr.isVirtualKeyboard && editorActive
            ) {
                updateDecorLocation()
                val anchor = lastCursorAnchorInfo
                if (anchor != null) onUpdateCursorAnchorInfo(anchor)
                else workaroundNullCursorAnchorInfo()
                currentInputConnection?.monitorCursorAnchor()
            }
        }
    }

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        // Physical-keyboard candidates need a full coordinate canvas, not a visible soft keyboard.
        win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, inputWindowHeight())
    }

    private val insets = ImeInsets()

    internal val isVivoGlobalSearch: Boolean
        get() = currentInputEditorInfo?.packageName == "com.vivo.globalsearch"

    override fun onComputeInsets(outInsets: Insets) {
        val virtual = inputDeviceMgr.isVirtualKeyboard
        insets.compute(outInsets, inputView, decorView, virtual,
            virtual && useCompactTabletWindow() && tabletSmallKeyboardMode())
    }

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
        if (event.isPrintingKey || keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_DEL)
            inputView?.beforeExternalKey()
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
        if (accepted && currentInputConnection != null &&
            (event.isPrintingKey || keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_DEL)) {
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

    private var firstBindInput = true

    override fun onBindInput() {
        markInputActive()
        val uid = currentInputBinding.uid
        val pkgName = pkgNameCache.forUid(uid)
        postFcitxJob {
            // ensure InputContext has been created before focusing it
            activate(uid, pkgName)
        }
        if (firstBindInput) {
            firstBindInput = false
            // only use input method from subtype for the first `onBindInput`, because
            // 1. fcitx has `ShareInputState` option, thus reading input method from subtype
            //    everytime would ruin `ShareInputState=Program`
            // 2. im from subtype should be read once, when user changes input method from other
            //    app to a subtype of ours via system input method picker (on 34+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val subtype = inputMethodManager.currentInputMethodSubtype ?: return
                val im = SubtypeManager.inputMethodOf(subtype)
                postFcitxJob {
                    activateIme(im)
                }
            }
        }
    }

    /**
     * When input method changes internally (eg. via language switch key or keyboard shortcut),
     * we want to notify system that subtype has changed (see [^1]), then ignore the incoming
     * [onCurrentInputMethodSubtypeChanged] callback.
     * Input method should only be changed when user changes subtype in system input method picker
     * manually.
     */
    private var skipNextSubtypeChange: String? = null

    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val im = SubtypeManager.inputMethodOf(newSubtype)
            Timber.d("onCurrentInputMethodSubtypeChanged: im=$im")
            // don't change input method if this "subtype change" was our notify to system
            // see [^1]
            if (skipNextSubtypeChange == im) {
                skipNextSubtypeChange = null
                return
            }
            postFcitxJob {
                activateIme(im)
            }
        }
    }

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        recovery = null
        liveOutput?.abandon()
        liveOutput = null
        endTranslation()
        ArithmeticCommittedSuggestions.inputDispatched()
        EmojiRecommendation.endSession()
        pendingPartialText = ""
        learningEvidence.endSession()
        NineKeyLocalCandidates.clear()
        org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateFilter.clear()
        // 邮箱后缀是「光标前刚落了 @」的临时态，换编辑器/换会话一律不继承。
        org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.clearArmed()
        // P0-1: never carry a committed composition into a different editor.
        commitPreeditGuard.clear()
        markInputActive()
        revisions.editorChanged()
        commitHistory.clear()
        // 三.4: a new editor is a new ranking bucket, and nothing from the previous one applies.
        learning.start(attribute.packageName)
        undoJustRanForPress = false
        lastCursorAnchorInfo = null
        clearEditor.dismiss()
        // update selection as soon as possible
        // sometimes when restarting input, onUpdateSelection happens before onStartInput, and
        // initialSel{Start,End} is outdated. but it's the client app's responsibility to send
        // right cursor position, try to workaround this would simply introduce more bugs.
        selection.resetTo(attribute.initialSelStart, attribute.initialSelEnd)
        resetComposingState()
        // Requirement: a new editor starts from an empty preedit; the previous editor's letters
        // (and any render still in flight for them) belong to a dead generation.
        PreeditLifecycle.onInputStart()
        val flags = CapabilityFlags.fromEditorInfo(attribute)
        learningEvidence.startSession()
        capabilityFlags = flags
        inputDeviceMgr.onStartInput(attribute)
        if (!inputDeviceMgr.isVirtualKeyboard) currentInputConnection?.monitorCursorAnchor()
        val bindingUid = currentInputBinding?.uid
        val bindingPackage = bindingUid?.let { pkgNameCache.forUid(it) }
        val startSession = editorSession
        val startEngine = if (org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow.isPassword(attribute) ||
            getSharedPreferences("input-tools", Context.MODE_PRIVATE).getString("mode", "PINYIN") == "ENGLISH") "keyboard-us"
        else if (org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore.of(this).snapshot().selected.profile != null)
            "shuangpin" else "pinyin"
        // wait until InputContext created/activated
        postFcitxJob {
            if (startSession != editorSession) return@postFcitxJob
            if (bindingUid != null && bindingPackage != null) activate(bindingUid, bindingPackage)
            if (restarting) {
                // when input restarts in the same editor, focus out to clear previous state
                focus(false)
                // try focus out before changing CapabilityFlags,
                // to avoid confusing state of different text fields
            }
            // EditorInfo can be different in onStartInput and onStartInputView,
            // especially in browsers
            setCapFlags(flags)
            // Restore before the first physical key, even if Android never opens
            // onStartInputView until after that key requested the candidate window.
            if (startSession == editorSession) {
                activateIme(startEngine)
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
        window?.window?.decorView?.postDelayed({ runCatching { requestShowSelf(0) } }, 120L)
    }

    @Volatile
    private var pendingResumeView = false

    /**
     * Item 4: the settings toolbar item leaves the IME window before launching `MainActivity`.
     * The input side never hides itself; after the external activity the next editor start
     * asks the system to show this keyboard again. UI callers should call this immediately
     * before `startActivity`.
     */
    fun requestResumeAfterExternalActivity() {
        pendingResumeView = true
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        // G61 观测起点：从收到 onStartInputView 到第一帧可打字的完整跨度。
        val startupRequested = SystemClock.elapsedRealtime()
        if (pendingResumeView) {
            pendingResumeView = false
            window?.window?.decorView?.postDelayed({ runCatching { requestShowSelf(0) } }, 120L)
        }
        characterAction(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.WELCOME)
        // 冷启动的大头：整棵键盘视图的膨胀（26 键/九键由 prefs 决定）+ 窗口几何。
        UiTiming.measure("ime.startup.${StartupWorkPolicy.Task.ENSURE_VIEW.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
            ensureLiveInputView()
            maybeAutoFloatForWindowedHost()
            inputView?.setTabletSmallKeyboard(tabletSmallKeyboardMode())
            configureInputWindow()
        }
        val displayRequested = SystemClock.elapsedRealtime()
        val displaySession = editorSession
        val displayConnection = currentInputConnection
        val syntheticTimingEditor = BuildConfig.DEBUG && info.packageName == "org.fcitx.v058fixture"
        markInputActive()
        // 首次打字延迟 trace：键盘第一次真正显示（首键之前的最后一站）。
        StartupTrace.markOnce("ime.firstInputView")
        // 三.4: EditorInfo can differ between onStartInput and onStartInputView (browsers), so the
        // bucket is refreshed here as well.
        learning.setPackage(currentInputEditorInfo?.packageName)
        val uid = currentInputBinding?.uid
        val pkg = uid?.let { pkgNameCache.forUid(it) }
        val flags = capabilityFlags
        postFcitxJob {
            // 引擎队列等待：耗时如果大，说明 85ms 其实卡在引擎侧而不是视图膨胀。
            UiTiming.logSinceElapsed(
                "ime.startup.engineQueue",
                StartupWorkPolicy.SEGMENT_BUDGET_MS,
                startupRequested
            )
            if (displaySession != editorSession || displayConnection !== currentInputConnection) return@postFcitxJob
            UiTiming.measure("ime.startup.engineFocus", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
                if (uid != null && pkg != null) activate(uid, pkg)
                setCapFlags(flags)
                focus(true)
            }
            withContext(Dispatchers.Main) {
                if (displaySession == editorSession && displayConnection === currentInputConnection && !inputIdle) {
                    val elapsed = SystemClock.elapsedRealtime() - displayRequested
                    Timber.i("Startup input focused-ready elapsedMs=%d", elapsed)
                    if (syntheticTimingEditor) FixtureTimingTrace.log("G61Probe", "focusedMs=$elapsed")
                }
            }
        }
        val virtualKeyboard = UiTiming.measure(
            "ime.startup.${StartupWorkPolicy.Task.INPUT_DEVICE_EVAL.id}",
            StartupWorkPolicy.SEGMENT_BUDGET_MS
        ) { inputDeviceMgr.evaluateOnStartInputView(info, this) }
        val inputViewStartedAt = if (syntheticTimingEditor) SystemClock.elapsedRealtime() else 0L
        // Physical input still needs the selected pinyin/English engine restored in
        // this editor's native context. Keep the soft view hidden in physical mode.
        UiTiming.measure("ime.startup.${StartupWorkPolicy.Task.INPUT_VIEW_START.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
            inputView?.startInput(info, capabilityFlags, restarting, virtualKeyboard)
            // Also inspect text that was already in the editor before this IME opened.
        }
        val inputViewFinishedAt = if (syntheticTimingEditor) SystemClock.elapsedRealtime() else 0L
        if (virtualKeyboard) {
            // because onStartInputView will always be called after onStartInput,
            // editorInfo and capFlags should be up-to-date
            inputView?.doOnPreDraw { view ->
                if (displaySession == editorSession && displayConnection === currentInputConnection && !inputIdle) {
                    // G61 uses pre-draw for historical comparisons. The render submission
                    // is a separate milestone and the engine reports its own focused-ready time.
                    UiTiming.logSinceElapsed(
                        "ime.startup.firstFrame",
                        StartupWorkPolicy.SEGMENT_BUDGET_MS,
                        startupRequested
                    )
                    val readyAt = SystemClock.elapsedRealtime()
                    val elapsed = readyAt - displayRequested
                    Timber.i("Startup input frame-ready elapsedMs=%d", elapsed)
                    if (syntheticTimingEditor) {
                        FixtureTimingTrace.log(
                            "G61Probe",
                            "frameMs=$elapsed entryToWindowMs=${displayRequested - startupRequested} " +
                                "windowToStartMs=${inputViewStartedAt - displayRequested} " +
                                "startInputMs=${inputViewFinishedAt - inputViewStartedAt} " +
                                "startToDrawMs=${readyAt - inputViewFinishedAt} totalMs=${readyAt - startupRequested}"
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view.isHardwareAccelerated) {
                            val observer = view.viewTreeObserver
                            if (observer.isAlive) observer.registerFrameCommitCallback {
                                if (displaySession == editorSession && displayConnection === currentInputConnection && !inputIdle) {
                                    val committedAt = SystemClock.elapsedRealtime()
                                    FixtureTimingTrace.log("G61Probe", "frameSubmittedMs=${committedAt - startupRequested} " +
                                        "predrawToSubmitMs=${committedAt - readyAt}")
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Seed the overlay at the visible canvas edge even when the editor claims to
            // monitor cursor anchors; some editors never deliver an initial anchor callback.
            if (!decorLocationUpdated) updateDecorLocation()
            val anchor = lastCursorAnchorInfo
            if (anchor != null) onUpdateCursorAnchorInfo(anchor)
            else workaroundNullCursorAnchorInfo()
            currentInputConnection?.monitorCursorAnchor()
            if (contentSize[0] <= 0f || contentSize[1] <= 0f) {
                refreshPhysicalCandidateAnchor()
            }
        }
        // 同步段合计（视图 + 设备判定 + startInput）；异步段见 engineQueue / focused-ready。
        UiTiming.logSinceElapsed("ime.startup.total", StartupWorkPolicy.SEGMENT_BUDGET_MS, startupRequested)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        searchKeys.selectionChanged(oldSelEnd, newSelStart, newSelEnd)
        liveOutput?.let { output ->
            if (output.selection(newSelStart, newSelEnd, candidatesStart, candidatesEnd)) {
                if (translator == null) selection.resetTo(newSelStart, newSelEnd)
                return
            }
            output.abandon()
            liveOutput = null
        }
        if (translator != null) endTranslation()
        // onUpdateSelection can left behind when user types quickly enough, eg. long press backspace
        cursorUpdateIndex += 1
        // Host-side composition truth: -1/-1 means the span is closed, so no engine preedit may
        // be painted until a new composition opens.
        PreeditLifecycle.onHostComposingChanged(candidatesStart, candidatesEnd)
        handleCursorUpdate(newSelStart, newSelEnd, cursorUpdateIndex)
        learningEvidence.editorChanged()
        inputView?.updateSelection(newSelStart, newSelEnd)
    }

    private val contentSize = floatArrayOf(0f, 0f)
    private val decorLocation = floatArrayOf(0f, 0f)
    private val decorLocationInt = intArrayOf(0, 0)
    private var decorLocationUpdated = false

    private fun updateDecorLocation() {
        contentSize[0] = contentView.width.toFloat()
        contentSize[1] = contentView.height.toFloat()
        decorView.getLocationOnScreen(decorLocationInt)
        decorLocation[0] = decorLocationInt[0].toFloat()
        decorLocation[1] = decorLocationInt[1].toFloat()
        // contentSize and decorLocation can be completely wrong,
        // when measuring right after the very first onStartInputView() of an IMS' lifecycle
        if (contentSize[0] > 0 && contentSize[1] > 0) {
            decorLocationUpdated = true
        }
    }

    private var lastCursorAnchorInfo: CursorAnchorInfo? = null
    private val anchorPosition = floatArrayOf(0f, 0f, 0f, 0f)

    /**
     * anchor candidates view to bottom-left corner, only works if [decorLocationUpdated]
     */
    private fun workaroundNullCursorAnchorInfo() {
        anchorPosition[0] = 0f
        anchorPosition[1] = contentSize[1]
        anchorPosition[2] = 0f
        anchorPosition[3] = contentSize[1]
        candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
    }

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        lastCursorAnchorInfo = info
        val bounds = if (info.composingTextStart >= 0) info.getCharacterBounds(info.composingTextStart) else null
        if (bounds != null) {
            // anchor to start of composing span instead of insertion mark if available
            val horizontal =
                if (candidatesView?.layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.right else bounds.left
            anchorPosition[0] = horizontal
            anchorPosition[1] = bounds.bottom
            anchorPosition[2] = horizontal
            anchorPosition[3] = bounds.top
        } else {
            anchorPosition[0] = info.insertionMarkerHorizontal
            anchorPosition[1] = info.insertionMarkerBottom
            anchorPosition[2] = info.insertionMarkerHorizontal
            anchorPosition[3] = info.insertionMarkerTop
        }
        // avoid calling `decorView.getLocationOnScreen` repeatedly
        if (!decorLocationUpdated) {
            updateDecorLocation()
        }
        if (anchorPosition.any(Float::isNaN)) {
            // anchor candidates view to bottom-left corner in case CursorAnchorInfo is invalid
            workaroundNullCursorAnchorInfo()
            return
        }
        // params of `Matrix.mapPoints` must be [x0, y0, x1, y1]
        info.matrix.mapPoints(anchorPosition)
        val (xOffset, yOffset) = decorLocation
        anchorPosition[0] -= xOffset
        anchorPosition[1] -= yOffset
        anchorPosition[2] -= xOffset
        anchorPosition[3] -= yOffset
        candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
    }

    private fun handleCursorUpdate(newSelStart: Int, newSelEnd: Int, updateIndex: Int) {
        if (selection.consume(newSelStart, newSelEnd)) {
            return // do nothing if prediction matches
        } else {
            // cursor update can't match any prediction: it's treated as a user input
            traceArithmeticOffer { "unexpectedSelection start=$newSelStart end=$newSelEnd expected=${selection.latest.start}/${selection.latest.end}" }
            revisions.cursorChanged()
            ArithmeticCommittedSuggestions.inputDispatched()
            selection.resetTo(newSelStart, newSelEnd)
            // A real caret/selection move (not our own prediction) belongs to a new generation:
            // whatever preedit render was queued for the previous caret must not land now.
            PreeditLifecycle.onSelectionChanged()
        }
        val cursorSession = inputSessionId
        val cursorConnection = currentInputConnection ?: return
        fun cursorIsCurrent() = cursorSession == inputSessionId && cursorConnection === currentInputConnection
        // A real cursor/selection move also invalidates ephemeral native word
        // context, even when no candidates or composing text are visible.
        if (composing.isEmpty()) {
            // A manual caret move can expose an already committed sentence or
            // completed word. Never scan an active selection or composition.
            // Escape first: a bare reset() commits whatever preedit libime still holds, and a
            // caret move is exactly when a stale preedit must be dropped, not typed out.
            postFcitxJob {
                if (cursorIsCurrent() && updateIndex == cursorUpdateIndex) {
                    sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                    reset()
                }
            }
            return
        }
        // A live nonempty selection is not an in-preedit cursor move.
        if (newSelStart != newSelEnd) return
        // check if cursor inside composing text
        if (composing.contains(newSelStart)) {
            if (ignoreSystemCursor) return
            // fcitx cursor position is relative to client preedit (composing text)
            val position = newSelStart - composing.start
            // move fcitx cursor when cursor position changed
            if (position != composingText.cursor) {
                // cursor in InvokeActionEvent counts by "UTF-8 characters"
                val codePointPosition = composingText.codePointCountUntil(position)
                postFcitxJob {
                    if (!cursorIsCurrent() || updateIndex != cursorUpdateIndex) return@postFcitxJob
                    Timber.d("handleCursorUpdate: move fcitx cursor to $codePointPosition")
                    moveCursor(codePointPosition)
                }
            }
        } else {
            Timber.d("handleCursorUpdate: focus out/in")
            resetComposingState()
            // cursor outside composing range, finish composing as-is
            currentInputConnection?.finishComposingText()
            PreeditLifecycle.onSelectionChanged()
            // `fcitx.reset()` here would commit preedit after new cursor position
            // since we have `ClientUnfocusCommit`, focus out and in would do the trick
            postFcitxJob {
                if (!cursorIsCurrent()) return@postFcitxJob
                // ClientUnfocusCommit would otherwise write the stale preedit into the editor.
                sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                focus(false)
                focus(true)
            }
        }
    }

    // because setComposingText(text, cursor) can only put cursor at end of composing,
    // sometimes onUpdateSelection would receive event with wrong cursor position.
    // those events need to be filtered.
    // because of https://android.googlesource.com/platform/frameworks/base.git/+/refs/tags/android-11.0.0_r45/core/java/android/view/inputmethod/BaseInputConnection.java#851
    // it's not possible to set cursor inside composing text
    /** G28：组合文本样式策略（默认 FULL，保持既有观感）。 */
    private fun composingMode(): ComposingStyle.Mode = ComposingStyle.mode(
        org.fcitx.fcitx5.android.data.prefs.AppPrefs.getInstance().internal.composingHostStyle.getValue()
    )

    private fun updateComposingText(rawText: FormattedText) {
        val text = normalizeComposingText(rawText)
        val ic = currentInputConnection ?: return
        val lastSelection = selection.latest
        // InputConnection exposes no composing-span accessor (only Editable does), so the host
        // side gate relies on PreeditLifecycle generation invalidation plus the echo guard.
        ic.beginBatchEdit()
        if (text.isNotEmpty() && commitPreeditGuard.shouldIgnore(text.toString())) {
            // Task A: after a partial commit the engine keeps sending the whole old composition for
            // a frame while the host already composes the remainder we re-seated. Dropping the
            // stale frame must not tear that remainder down again.
            val seated = PreeditLifecycle.seatedRemainderText
            if (seated.isNotEmpty()) {
                ic.endBatchEdit()
                return
            }
            // A candidate commit already replaced the composition; this InputPanelEvent is stale.
            // Clear whatever the host still shows as composing text so the typed letters cannot
            // linger in the editor (and be committed a second time later).
            composing.clear()
            composingText = FormattedText.Empty
            // P0-1: the keyboard preview above the strip is fed from NineKeyLocalCandidates and is
            // not repainted by an empty preedit event, so clear it here as well. Otherwise the
            // committed pinyin (`nibushi`) keeps sitting above the candidates after上屏.
            NineKeyLocalCandidates.setPreedit(null)
            NineKeyLocalCandidates.setSegmentationPreview(null)
            closeHostComposition(ic)
            ic.endBatchEdit()
            return
        }
        if (composingText.spanEquals(text)) {
            // composing text content is up-to-date
            // update cursor only when it's not empty AND cursor position is valid
            if (text.length > 0 && text.cursor >= 0) {
                val p = text.cursor + composing.start
                if (p != lastSelection.start) {
                    Timber.d("updateComposingText: set Android selection ($p, $p)")
                    ic.setSelection(p, p)
                    selection.predict(p)
                }
            }
        } else {
            // composing text content changed
            Timber.d("updateComposingText: lastSelection=$lastSelection")
            if (text.isEmpty()) {
                if (composing.isEmpty()) {
                    // do not reset saved selection range when incoming composing
                    // and saved composing range are both empty:
                    // composing.start is invalid when it's empty.
                    selection.predict(lastSelection.start)
                } else {
                    // clear composing text, put cursor at start of original composing
                    selection.predict(composing.start)
                    composing.clear()
                }
                ic.setComposingText("", 1)
            } else {
                val start = if (composing.isEmpty()) lastSelection.start else composing.start
                composing.update(start, start + text.length)
                // skip cursor reposition when:
                // - preedit cursor is at the end
                // - cursor position is invalid
                if (text.cursor == text.length || text.cursor < 0) {
                    selection.predict(composing.end)
                    ic.setComposingText(ComposingSpanApplier.apply(text, composingMode(), highlightColor), 1)
                } else {
                    val p = text.cursor + composing.start
                    selection.predict(p)
                    ic.setComposingText(ComposingSpanApplier.apply(text, composingMode(), highlightColor), 1)
                    ic.setSelection(p, p)
                }
            }
            Timber.d("updateComposingText: length=%d", text.length)
        }
        composingText = text
        // Publish the composition the strip is allowed to paint. Empty closes the gate hard, so
        // the next stale panel/client event cannot repaint the letters that were just cleared.
        PreeditLifecycle.onCompositionApplied(text.toString())
        // P0-1: the letters above the strip are what the user reports as "residue"; log them so a
        // post-commit PREVIEW with the same pinyin proves the guard did not swallow the echo.
        PreeditTrace.previewShown(text.toString())
        ic.endBatchEdit()
    }

    /**
     * Client-side compositions must not keep libime's syllable separators for short runs:
     * "t b" would otherwise be visible to the editor and later committed verbatim. Only
     * pinyin-like 1-2 letter segments are collapsed; real English phrases and nine-key local
     * preedit are left untouched.
     */
    private fun normalizeComposingText(text: FormattedText): FormattedText {
        if (NineKeyLocalCandidates.preedit() != null) return text
        val raw = text.toString()
        if (raw.isEmpty() || raw.length < 3) return text
        val (merged, mergedCursor) =
            LatinPreeditNormalizer.mergeCompositionWithCursor(raw, text.cursor)
        if (merged == raw && mergedCursor == text.cursor) return text
        return FormattedText(
            arrayOf(merged),
            intArrayOf(TextFormatFlag.HighLight.flag),
            mergedCursor
        )
    }

    /**
     * Finish composing text and leave cursor position as-is.
     * Also updates internal composing state of [FcitxInputMethodService].
     */
    fun finishComposing() {
        val ic = currentInputConnection ?: return
        if (composing.isEmpty() && composingText.isEmpty()) return
        composing.clear()
        composingText = FormattedText.Empty
        ic.finishComposingText()
        PreeditLifecycle.onCompositionClosed()
    }

    @SuppressLint("RestrictedApi")
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        // Inline suggestions need Android 11+; keep the guard explicit even though the
        // annotation already restricts the override.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        // ignore inline suggestion when disabled by user || using physical keyboard with floating candidates view
        if (!inlineSuggestions || !inputDeviceMgr.isVirtualKeyboard) return null
        // G9: never offer suggestions while editing a password field, and never without an
        // editor that currently has focus (currentInputEditorInfo is null in that case).
        // The platform only lets an autofill service fill InlineSuggestion content, so the
        // IME side can only hand out the request spec; the clipboard text itself is surfaced
        // by the bar's clipboard chip, filtered through InlineSuggestionPolicy.
        if (PasswordFieldPolicy.isPassword(currentInputEditorInfo)) return null
        // Never crash the keyboard because a style or a platform detail is unavailable:
        // no request is better than a dead IME.
        return runCatching { buildInlineSuggestionsRequest() }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!inlineSuggestions || !inputDeviceMgr.isVirtualKeyboard) return false
        return inputView?.handleInlineSuggestions(response) == true
    }

    override fun onWindowHidden() {
        recovery = null
        endTranslation()
        // 三.4 SWITCHED: keyboard dismissed with candidates still on screen — none was wanted.
        learning.noteSwitchAway()
        // 收键盘前把部分提交暂存的字补落屏：窗口一关 currentInputConnection 就没了，暂存字会丢。
        runCatching { flushPendingPartialText("window-hidden") }
        // Requirement: switching apps must not leave the previous editor's pinyin behind. The
        // host keeps its own composing text, so clear it explicitly instead of relying on the
        // next onStartInput, which may never come for the editor the user left.
        runCatching {
            currentInputConnection?.let { closeHostComposition(it) }
            NineKeyLocalCandidates.clear()
        }
        resetEnginePreedit("window-hidden")
        Timber.d("candidate window hidden reason=%s", "ime-window-hidden")
        inputView?.hideCandidateSurfaces("ime-window-hidden")
        super.onWindowHidden()
        // Hide can precede finishInputView on some devices. Detach voice capture now.
        inputView?.finishInput()
        endVoiceCaptureForeground()
        scheduleIdleRelease()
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

    private fun resetCachedInputStateAsync() {
        lifecycleScope.launch(Dispatchers.Default) {
            runCatching { fcitx.runOnReady { resetCachedInputState() } }
                .onFailure { timber.log.Timber.w(it, "Cached input state reset deferred") }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        if (finishingInput) searchKeys.cancel()
        recovery = null
        endTranslation()
        hideCandidateOverlays("finish-input-view")
        ArithmeticCommittedSuggestions.inputDispatched()
        // 三.4 SWITCHED: read the session before anything below resets the composition.
        learning.noteSwitchAway()
        // Requirement: closing the view invalidates every pending preedit render.
        PreeditLifecycle.onInputFinish()
        // The character says goodbye only when the keyboard itself is dismissed, not on focus move.
        characterAction(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.GOODBYE)

        // Cached metadata only: safe to touch from the caller thread.
        // Never block the caller (main) thread on the engine: closing the IME used to wait here.
        resetCachedInputStateAsync()
        inputView?.finishInput()
        endVoiceCaptureForeground()
        decorLocationUpdated = false
        inputDeviceMgr.onFinishInputView()
        currentInputConnection?.apply {
            flushPendingPartialText("finish-input-view")
            finishComposingText()
            monitorCursorAnchor(false)
        }
        EmojiRecommendation.endSession()
        resetComposingState()
        // Focus can move without onFinishInput on some editors; drop the engine preedit here so a
        // later reopen never starts from the previous field's pinyin.
        resetEnginePreedit("finish-input-view")
        scheduleIdleRelease()
        val epoch = idleEpoch
        fcitx.runIfReady {
            if (inputIdle && !physicalEditorActive && idleEpoch == epoch && !serviceDestroyed) focus(false)
        }
        showingDialog?.dismiss()
    }

    override fun onFinishInput() {
        searchKeys.cancel()
        recovery = null
        endTranslation()
        hideCandidateOverlays("finish-input")
        ArithmeticCommittedSuggestions.inputDispatched()
        // 失焦前补一次落屏：这里原来直接清掉暂存字，用户选的字就永久丢了。
        runCatching { flushPendingPartialText("finish-input") }
        EmojiRecommendation.endSession()
        pendingPartialText = ""
        // 三.4 SWITCHED: read the session before anything below resets the composition.
        learning.noteSwitchAway()
        // Same as onWindowHidden: drop the host's composing text when focus moves to another app.
        runCatching {
            currentInputConnection?.let { closeHostComposition(it) }
            NineKeyLocalCandidates.clear()
        }
        resetEnginePreedit("finish-input")
        PreeditLifecycle.onInputFinish()
        learningEvidence.endSession()
        DraftRecoveryStore.clear(this)
        editorActive = false
        revisions.editorChanged()
        commitHistory.clear()
        // A new editor starts a new session: allow the automatic small-window choice again.
        userDockedThisSession = false
        autoFloatingCheckedSession = -1L
        // Cached metadata only: safe to touch from the caller thread.
        // Never block the caller (main) thread on the engine: closing the IME used to wait here.
        resetCachedInputStateAsync()
        clearEditor.dismiss()
        inputView?.finishInput()
        endVoiceCaptureForeground()
        Timber.d("onFinishInput")
        capabilityFlags = CapabilityFlags.DefaultFlags
        inputIdle = true
        reevaluateIdleRelease()
    }

    override fun onUnbindInput() {
        learningEvidence.endSession()
        editorActive = false
        inputIdle = true
        reevaluateIdleRelease()
        hardwareKeys.clear()
        cursorUpdateIndex = 0
        // currentInputBinding can be null on some devices under some special Multi-screen mode
        val uid = currentInputBinding?.uid ?: return
        Timber.d("onUnbindInput: uid=$uid")
        val epoch = idleEpoch
        fcitx.runIfReady {
            if (inputIdle && idleEpoch == epoch && !serviceDestroyed) deactivate(uid)
        }
    }

    private fun releaseRebuildableCaches() = InputCachePolicy.releaseIdle()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        InputCachePolicy.onTrim(level) { StorageBudget.enforceAsync(this) }
    }

    override fun onDestroy() {
        endTranslation()
        learningEvidence.endSession()
        serviceDestroyed = true
        editorActive = false
        physicalEditorActive = false
        inputIdle = true
        idleEpoch++
        FcitxDaemon.removeClientsChangedListener(onEngineClientsChanged)
        idleJob?.cancel()
        idleJob = null
        inputView?.finishInput()
        ClipboardManager.setInputActive(false)
        clearEditor.dismiss()
        endVoiceCaptureForeground()
        recreateInputViewPrefs.forEach {
            it.unregisterOnChangeListener(recreateInputViewListener)
        }
        keyCustomPreferences.unregisterOnSharedPreferenceChangeListener(keyCustomChangeListener)
        bindingToolbar.unregisterOnSharedPreferenceChangeListener(keyCustomChangeListener)
        bindingModes.unregisterOnSharedPreferenceChangeListener(keyCustomChangeListener)
        keyRefreshHandler.removeCallbacks(refreshBoundKeys)
        prefs.candidates.unregisterOnChangeListener(recreateCandidatesViewListener)
        ThemeManager.removeOnChangedListener(onThemeChangeListener)
        super.onDestroy()
        // Fcitx might be used in super.onDestroy()
        FcitxDaemon.disconnect(javaClass.name)
    }

    private var showingDialog: Dialog? = null

    fun showDialog(dialog: Dialog, onDismiss: (() -> Unit)? = null) {
        showingDialog?.dismiss()
        dialog.window?.also {
            if (dialog is android.app.AlertDialog) {
                org.fcitx.fcitx5.android.ui.common.glassDialogBackground(dialog.context)?.let(it::setBackgroundDrawable)
            }
            it.attributes.apply {
                token = decorView.windowToken
                type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
            }
            it.addFlags(
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            )
            it.setDimAmount(styledFloat(android.R.attr.backgroundDimAmount))
        }
        dialog.setOnDismissListener {
            if (showingDialog === dialog) showingDialog = null
            onDismiss?.invoke()
        }
        dialog.show()
        showingDialog = dialog
    }

    @Suppress("ConstPropertyName")
    companion object {


        const val DeleteSurroundingFlag = "org.fcitx.fcitx5.android.DELETE_SURROUNDING"

        /** 三.4: deleting the last commit within this window counts as "selected then deleted". */
        const val DELETE_AFTER_COMMIT_WINDOW_MS = 1500L

        /** 部分提交暂存字在停顿时补一次落屏的等待时间。 */
        const val PENDING_PARTIAL_FLUSH_MS = 900L

        /** 三.4: how many visible candidates are remembered for the switch-away negative sample. */
        private const val VISIBLE_CANDIDATE_WORD_LIMIT = 24
    }
}
