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
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputMethodSubtype
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.view.doOnPreDraw
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxInputEventObservers
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.StartupTrace
import org.fcitx.fcitx5.android.input.candidates.EnglishHabitContext
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedOffer
import org.fcitx.fcitx5.android.input.candidates.ArithmeticCommittedSuggestions
import org.fcitx.fcitx5.android.input.candidates.ArithmeticEditorPolicy
import org.fcitx.fcitx5.android.input.candidates.UnitConversionSuggestions
import org.fcitx.fcitx5.android.input.candidates.sentence.VerifiedSentencePrefix
import org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.input.preedit.PreeditTrace
import org.fcitx.fcitx5.android.core.SubtypeManager
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.input.modes.KeyboardSelectionIntent
import org.fcitx.fcitx5.android.input.modes.KeyboardSessionPolicy
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
import org.fcitx.fcitx5.android.data.keycustom.KeyBindings
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboardSession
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
import splitties.bitflags.hasFlag
import splitties.resources.styledColor
import timber.log.Timber
import kotlin.math.max

class FcitxInputMethodService : LifecycleInputMethodService() {

    private lateinit var fcitx: FcitxConnection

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

    private val jobs = Channel<Job>(capacity = Channel.UNLIMITED)

    private val hardwareKeys = HardwareKeyForwarder(this)

    private lateinit var pkgNameCache: PackageNameCache

    private lateinit var decorView: View
    private lateinit var contentView: FrameLayout
    private var inputView: InputView? = null
    private var candidatesView: CandidatesView? = null

    private val navbarMgr = NavigationBarManager()
    private val inputDeviceMgr: InputDeviceManager = InputDeviceManager onChange@{
        configureInputWindow()
        val w = window.window ?: return@onChange
        navbarMgr.evaluate(w, useVirtualKeyboard = it)
        sessionLifecycle.reevaluate()
    }

    private var capabilityFlags = CapabilityFlags.DefaultFlags

    private val selection = CursorTracker()
    private var translator: org.fcitx.fcitx5.android.input.translation.TranslationPanel? = null
    private val hostComposition = EditorComposition(this, selection, { editorActive }, { inputDeviceMgr.isVirtualKeyboard })
    private val undo = EditorUndo(this, hostComposition) { translator != null }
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
        if (translator != null || draftComposing() || hostComposition.partial.pending.isNotEmpty() ||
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
                PreeditLifecycle.lastShownPreedit.ifEmpty { hostComposition.composingText.toString() }
            }
        } else ""
        // Keep the engine and its candidate indices alive. Only detach the exact composing
        // span we own. No surrounding text deletion and no forced first candidate.
        if (hostComposition.composing.isNotEmpty()) {
            val raw = hostComposition.composingText.toString()
            val anchor = hostComposition.composing.start
            val detached = runCatching {
                TranslationHandoff.ownsSpan(anchor, hostComposition.composing.end, selection.latest.start,
                    selection.latest.end, raw, host.getTextBeforeCursor(raw.length, 0)) &&
                    host === hostConnection() && host.setComposingText("", 1)
            }.getOrDefault(false)
            if (!detached) {
                android.widget.Toast.makeText(this, R.string.hy_change, android.widget.Toast.LENGTH_SHORT).show()
                return false
            }
            selection.resetTo(anchor)
            hostComposition.detachHostSpan()
        }
        hostStart = selection.latest.start
        hostEnd = selection.latest.end
        val selected = if (hostStart != hostEnd) host.getSelectedText(0)?.toString().orEmpty() else ""
        val prefix = hostComposition.partial.pending
        if (reading.isEmpty() && prefix.isEmpty()) changeTranslationRoute()
        else {
            englishPrefix.clear()
            revisions.editorChanged()
            revisions.cursorChanged()
            undo.commitHistory.clear()
            hostComposition.commitPreeditGuard.clear()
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
        // Clearing the draft starts a new composition on the same editor. Invalidate
        // outstanding native results and queued letters, including a claimed burst.
        englishPrefix.clear()
        revisions.editorChanged()
        hostComposition.partial.take()
        revisions.cursorChanged()
        inputView?.clearTranslationKeys()
        hostComposition.resetComposingState()
        hostComposition.resetEnginePreedit("translation-clear", orderedClear = true)
        selection.resetTo(0)
    }

    private fun changeTranslationRoute() {
        englishPrefix.clear()
        revisions.editorChanged()
        undo.commitHistory.clear()
        revisions.cursorChanged()
        hostComposition.partial.take()
        hostComposition.commitPreeditGuard.clear()
        inputView?.clearTranslationKeys()
        hostComposition.resetComposingState()
        hostComposition.resetEnginePreedit("translation-route", orderedClear = true)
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

    /** Last composition applied by this service, available only while its composing range is live. */
    internal fun appliedHostComposition(): String? =
        if (currentInputConnection != null && hostComposition.composing.isNotEmpty()) hostComposition.composingText.toString() else null

    internal fun canCommitVerifiedSentencePrefix(prefix: VerifiedSentencePrefix): Boolean =
        hostComposition.partial.pending.isEmpty() && hostComposition.partial.written.isEmpty() &&
            editorActive && isInputViewShown && prefix.matchesComposition(hostComposition.latestPanelPreedit) &&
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
        val remainder = CommitRemainderPlanner.plan(hostComposition.latestPanelPreedit, prefix.text)
        val output = org.fcitx.fcitx5.android.input.candidates.NineKeyScript.output(this, prefix.text)
        commits.commit(output, cursor = -1, arithmeticToken = null, verifiedRemainder = remainder)
        return true
    }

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
                hostComposition.composingText.toString().replace(" ", "").ifEmpty {
                    clientPreeditCached.toString().replace(" ", "").ifEmpty {
                        inputPanelCached.preedit.toString().replace(" ", "")
                    }
                }
            }
        }.getOrElse { "" }

    val directEditGeneration: Long get() = revisions.movement

    private var cursorUpdateIndex: Int = 0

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

    // A live style/key change doesn't get another framework onStartInputView callback.
    // Let the new mode controller join this editor before accepting toolbar taps.
    private fun rebuildForSettings(theme: Theme, candidates: Boolean = false) {
        val session = inputSessionId
        val connection = currentInputConnection
        val resume = editorActive && isInputViewShown && connection != null
        if (candidates) replaceInputViews(theme) else replaceInputView(theme)
        if (resume && editorActive && session == inputSessionId && connection === currentInputConnection) {
            currentInputEditorInfo?.let {
                inputView?.startInput(it, capabilityFlags, restarting = true, virtualKeyboard = inputDeviceMgr.isVirtualKeyboard)
            }
        }
    }

    @Keep
    private val recreateInputViewListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        rebuildForSettings(ThemeManager.activeTheme)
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
            rebuildForSettings(ThemeManager.activeTheme)
        }
    }
    private val keyCustomChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        val affected = when (prefs) {
            keyCustomPreferences -> KeyCustomStore.requiresNewKeys(key)
            bindingModes -> if (key == null || key == KeyboardModeStore.KEY_ENABLED) {
                val previous = languagePolicy
                val enabled = keyboardModes.snapshot().enabledIds
                val changed = previous.englishEnabled != (KeyboardMode.English.id in enabled) ||
                    previous.selected.id !in enabled
                if (changed) refreshLanguagePolicy(currentInputEditorInfo)
                changed || KeyBindings.hasTools(this)
            } else false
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
                rebuildForSettings(theme, candidates = true)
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
    private val captureOrigin: (FcitxEvent<*>) -> Unit = { NativeInputOwnership.capture(it) }
    private val letterQueue = QueuedLetters<FcitxAPI.VirtualLetter>()

    internal val fullPinyinActive get() = inputView?.fullPinyinActive == true
    internal fun waitingForSpelling() = letterQueue.waiting(inputSessionId, currentInputConnection)

    internal fun trackBackspace(owner: Long, editor: InputConnection, job: Job) {
        org.fcitx.fcitx5.android.input.candidates.CandidateWarmup.onSpellingInput()
        val pending = letterQueue.backspace(owner, editor)
        job.invokeOnCompletion { letterQueue.finish(pending) }
    }
    private var queuedTapEpoch = -1L

    internal fun eraseUnsentLetter(): Boolean {
        val editor = currentInputConnection ?: return false
        if (translator != null || !isInputViewShown || !editorActive || isEnglishKeyboardActive() ||
            !fullPinyinActive || NineKeyLocalCandidates.preedit() != null ||
            hostComposition.partial.pending.isNotEmpty() || hostComposition.partial.written.isNotEmpty() ||
            currentInputEditorInfo == null || PasswordFieldPolicy.isPassword(currentInputEditorInfo) ||
            !revisions.tapImmediatelyAfter(queuedTapEpoch)) return false
        val pending = inputView?.pendingModeSpelling() ?: return false
        val caret = selection.latest
        val span = hostComposition.composing
        if (!QueuedLetters.atTypingEnd(caret.start, caret.end, span.end.takeIf { span.isNotEmpty() },
                hostComposition.composingText.toString(), pending)) return false
        val key = pending.last()
        if (!letterQueue.erase(inputSessionId, editor, directEditGeneration) { it.act.singleOrNull() == key }) return false
        queuedTapEpoch = keyDispatchEpoch
        return true
    }

    private val englishPrefix = EnglishTapPrefix()

    private fun atWordEnd(): Boolean {
        val caret = selection.latest
        val span = hostComposition.composing
        return caret.start == caret.end && caret.end >= 0 && (span.isEmpty() || span.end == caret.end)
    }

    internal fun showPendingEnglishBeforeSwitch() {
        val editor = currentInputConnection ?: return
        if (!englishKeyboardActive || languagePolicy.asciiOnly || translator != null || !editorActive || !atWordEnd()) return
        englishPrefix.beforeSwitch(editor, inputSessionId, directEditGeneration, keyDispatchEpoch,
            SystemClock.uptimeMillis(), appliedHostComposition())?.let(hostComposition::showEnglishPrefix)
    }

    internal fun postLetter(key: FcitxAPI.VirtualLetter, editor: InputConnection) {
        val session = inputSessionId
        if (englishKeyboardActive && languagePolicy.selected == KeyboardMode.English &&
            !languagePolicy.asciiOnly && translator == null && editorActive && atWordEnd()) {
            englishPrefix.tap(editor, session, directEditGeneration, keyDispatchEpoch,
                SystemClock.uptimeMillis(), key.act.single(), appliedHostComposition())?.let {
                hostComposition.showEnglishPrefix(it)
            }
        } else {
            englishPrefix.clear()
            org.fcitx.fcitx5.android.input.candidates.CandidateWarmup.onSpellingInput()
        }
        synchronized(letterQueue) {
            if (queuedTapEpoch + 1 != keyDispatchEpoch) letterQueue.barrier()
            queuedTapEpoch = keyDispatchEpoch
            val run = letterQueue.offer(session, editor, directEditGeneration, key) ?: return
            enqueueEngineJob {
                if (!letterQueue.canDispatch(run)) return@enqueueEngineJob
                fcitx.runOnReady {
                    if (!letterQueue.canDispatch(run)) return@runOnReady
                    // Reserve one key at a time, after entering the native dispatcher.
                    // A tap can still cancel the unsent suffix while libime processes the prefix.
                    sendLetters {
                        if (session == inputSessionId && editor === currentInputConnection)
                            letterQueue.take(run)
                        else null
                    }
                }
            }.invokeOnCompletion { letterQueue.finish(run) }
        }
    }

    private fun postEngineJob(block: suspend () -> Unit): Job = synchronized(letterQueue) {
        letterQueue.barrier()
        enqueueEngineJob(block)
    }

    private fun enqueueEngineJob(block: suspend () -> Unit): Job {
        val owner = NativeInputOwnership.Owner(inputOwnerToken, inputSessionId, currentInputConnection)
        val job = fcitx.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            NativeInputOwnership.inScope(owner) { block() }
        }
        if (jobs.trySend(job).isFailure) job.cancel()
        return job
    }

    private val sessionLifecycle: InputSessionLifecycle by lazy(LazyThreadSafetyMode.NONE) {
        InputSessionLifecycle(lifecycleScope,
            physicalConnection = { !inputDeviceMgr.isVirtualKeyboard && currentInputConnection != null },
            clipboard = { ClipboardManager.setInputActive(it, currentInputEditorInfo != null && !PasswordFieldPolicy.isPassword(currentInputEditorInfo)) },
            timeoutMs = { AdaptiveInputPolicy.idleDelayMs },
            release = ::releaseIdleSession)
    }
    private val inputIdle get() = sessionLifecycle.idle
    private val editorActive get() = sessionLifecycle.active
    private val serviceDestroyed get() = sessionLifecycle.destroyed
    private val revisions = EditorRevisions()
    private val editorSession get() = revisions.session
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
            releaseRebuildableCaches()
            FcitxDaemon.pauseIfOnlyClient(javaClass.name, stillIdle)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Idle release skipped")
        }
    }

    fun confirmClearEditor(dialogContext: Context, originalStart: Int = -1, originalEnd: Int = -1) =
        clearEditor.show(dialogContext, originalStart, originalEnd, translator)

    /** The shortcut targets the routed connection, including a translation draft. */
    internal suspend fun clearBoundEditor(ic: InputConnection, current: () -> Boolean): Boolean {
        if (!current()) return false
        hostComposition.partial.take() // also cancel the delayed hostComposition.partial-candidate commit
        hostComposition.latestPanelPreedit = ""
        hostComposition.forgetRemainder()
        undo.invalidateCommitRecovery()
        hostComposition.resetComposingState()
        PreeditLifecycle.onCompositionClosed()
        undo.commitHistory.clear()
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
        if (hostComposition.composing.isEmpty() && !local.isNullOrEmpty()) {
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
            undo.invalidateCommitRecovery()
            undo.commitHistory.recordPaste(text, start, PasswordFieldPolicy.allowsLearning(currentInputEditorInfo))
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
        FcitxInputEventObservers.add(captureOrigin)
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
        QueuedOperation.consume(lifecycleScope, jobs)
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
        keyboardSession.finish(CompactKeyboard.mode())
        appsRevision = CompactKeyboard.appsRevision
        sizeRevision = CompactKeyboard.sizeRevision
        stopObservingKeyboard = CompactKeyboard.observe(::onKeyboardPreferencesChanged)
        CompactKeyboard.applySplit(compactKeyboardMode() == CompactKeyboard.Mode.HANDED)
        if (inputIdle) sessionLifecycle.hide()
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
            if (panelPreedit != hostComposition.latestPanelPreedit) translator?.onKeyboardInput()
            hostComposition.latestPanelPreedit = panelPreedit
            if (panelPreedit.isEmpty() && hostComposition.composing.isEmpty()) {
                PreeditLifecycle.onCompositionApplied("")
            } else if (panelPreedit.isNotEmpty() && !hostComposition.commitPreeditGuard.shouldIgnore(panelPreedit)) {
                hostComposition.extendSeatedRemainderFromPanel(event.data.preedit)
                PreeditLifecycle.onCompositionApplied(panelPreedit)
            }
        }
        when (event) {
            is FcitxEvent.CandidateListEvent -> {
                // 三.4: the visible strip is a negative sample source; keep only what it shows.
                undo.learning.visibleCandidateWords = event.data.candidates.asSequence()
                    .filter { it.isNotBlank() }
                    .take(VISIBLE_CANDIDATE_WORD_LIMIT)
                    .toList()
            }

            is FcitxEvent.CommitStringEvent -> {
                englishPrefix.clear()
                DraftRecoveryStore.clear(this)
                val text = if (englishKeyboardActive) EnglishLatinWidth.normalize(event.data.text)
                    else event.data.text
                val echo = englishEcho
                englishEcho = null
                if (echo != null && echo.session == inputSessionId && echo.epoch == keyDispatchEpoch &&
                    (englishKeyboardActive || echo.switching) && echo.raw == text &&
                    android.os.SystemClock.uptimeMillis() <= echo.deadline
                ) return
                learningEvidence.nativeCommit(text, event.data.cursor, event.data.learningReceipt) {
                    val receipt = event.data.learningReceipt
                    val candidate = if (receipt.isNullOrEmpty()) text in undo.learning.visibleCandidateWords
                        else receipt.size == 4 && receipt[3] == text && receipt[2] == hostComposition.currentSessionCode()
                    commits.commit(text, event.data.cursor, null, nativeCandidate = candidate, fromEngine = true)
                }
            }
            is FcitxEvent.KeyEvent -> event.data.let event@{
                if (it.states.virtual) {
                    // KeyEvent from virtual keyboard
                    when (it.sym.sym) {
                        FcitxKeyMapping.FcitxKey_BackSpace -> undo.handleBackspaceKey()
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
                val text = if (englishKeyboardActive) EnglishLatinWidth.normalize(event.data) else event.data
                val editor = currentInputConnection
                val projected = if (englishKeyboardActive && editor != null && !languagePolicy.asciiOnly &&
                    translator == null && editorActive && atWordEnd() && (text.cursor < 0 || text.cursor == text.length)) {
                    englishPrefix.preedit(editor, inputSessionId, directEditGeneration, keyDispatchEpoch,
                        SystemClock.uptimeMillis(), text.toString(), appliedHostComposition(),
                        switching = keyboardIntent.awaiting(languagePolicy.selected))
                } else {
                    englishPrefix.clear()
                    null
                }
                if (projected != null) hostComposition.showEnglishPrefix(projected)
                else hostComposition.updateComposingText(text)
            }
            is FcitxEvent.DeleteSurroundingEvent -> {
                val (before, after) = event.data
                undo.handleDeleteSurrounding(before, after)
            }
            is FcitxEvent.IMChangeEvent -> {
                if (event.data.uniqueName == "keyboard-us" && !languagePolicy.acceptsUsEngine) {
                    // An old app context or native shortcut can report US after the
                    // language was removed. A newer switch always wins the queue.
                    val owner = inputSessionId
                    englishKeyboardActive = false
                    if (editorActive) postFcitxJob {
                        val policy = languagePolicy
                        if (owner == inputSessionId && !policy.acceptsUsEngine &&
                            inputMethodEntryCached.uniqueName == "keyboard-us") activateIme(policy.engine)
                    }
                    return
                }
                englishKeyboardActive = event.data.uniqueName == "keyboard-us"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    languagePolicy.acceptsSubtype(event.data.uniqueName)) {
                    val im = event.data.uniqueName
                    val subtype = SubtypeManager.subtypeOf(im) ?: return
                    skipNextSubtypeChange = im
                    // [^1]: notify system that input method subtype has changed
                    switchInputMethod(InputMethodUtil.componentName, subtype)
                }
            }
            is FcitxEvent.StatusAreaEvent -> {
                englishKeyboardActive = event.data.im.uniqueName == "keyboard-us" && languagePolicy.acceptsUsEngine
            }
            else -> {}
        }
        // The current view must see the same event after it has updated editor ownership and
        // composition state, even when the host receives only the input-panel callback.
        if (inputDeviceMgr.isVirtualKeyboard) inputView?.dispatchFcitxEvent(event)
        else candidatesView?.dispatchFcitxEvent(event)
    }

    internal suspend fun rewriteExpandedSpelling(old: String, target: String) =
        hostComposition.rewriteExpandedSpelling(old, target)

    fun undoLastCommitAfterLongPress() = undo.undoLastCommitAfterLongPress()
    fun resetUndoCommitGuard() = undo.resetUndoCommitGuard()
    fun deleteWordBeforeCursor() = undo.deleteWordBeforeCursor()
    fun deleteWordBeforeCursorForRepeat() = undo.deleteWordBeforeCursorForRepeat()
    fun deleteSentenceBeforeCursor() = undo.deleteSentenceBeforeCursor()
    fun undoLastCommit() = undo.undoLastCommit()

    private fun handleReturnKey() {
        // 拼音方案允许直接打大写字母（如 E、KFC），这类组合不会被引擎当作候选上屏。
        // 若此时直接执行“输出/发送”动作，组合内容会丢字，宿主还可能顺势收起输入法。
        // 先把它当作普通文本上屏，用户再按一次输出键即可。
        val pending = hostComposition.composingText.toString()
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

    private val commits = EditorCommits(this, hostComposition, undo, learningEvidence) { inputView }

    internal fun repairPartialOnset(prefix: String, panel: String, corrected: String) =
        hostComposition.repairPartialOnset(prefix, panel, corrected)

    internal fun stashPendingPartialText(text: String) = hostComposition.stashPendingPartialText(text)

    internal fun flushPendingPartialText(reason: String, panel: String = hostComposition.latestPanelPreedit) =
        hostComposition.flushPendingPartialText(reason, panel)

    internal suspend fun backspacePartialRemainder(engine: FcitxAPI, owner: Long, connection: InputConnection) =
        undo.backspacePartialRemainder(engine, owner, connection)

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
            if (hostComposition.composing.isNotEmpty()) {
                if (!stripComposition) return null
                val start = hostComposition.composing.start - extracted.startOffset
                val end = hostComposition.composing.end - extracted.startOffset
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
                else commits.commit(text, -1, null, localRemainder = remainingDigits)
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
            compositionStart = hostComposition.composing.start,
            compositionEnd = hostComposition.composing.end,
            composition = if (hostComposition.composing.isNotEmpty()) hostComposition.composingText.toString() else null,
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
        commitText(org.fcitx.fcitx5.android.input.candidates.NineKeyScript.output(this, offer.unit.replacement))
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
            hostComposition.composing.isNotEmpty() || PreeditLifecycle.isComposing || NineKeyLocalCandidates.preedit() != null ||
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
        commits.commit(rawText0, cursor, arithmeticToken)
    }

    /** A verified full-code selection consumes the misspelling too, including leftover letters. */
    internal fun commitWholeReading(text: String, pendingCode: String? = null): Boolean {
        return commits.commit(text, -1, null, CommitRemainderPlanner.Plan.finish("whole-reading"), pendingCode = pendingCode)
    }

    // The Latin engine may emit the old composing word again when Escape resets it.
    private data class EnglishEcho(val raw: String, val session: Long, val epoch: Long, val deadline: Long,
        val switching: Boolean = false)
    private var englishEcho: EnglishEcho? = null

    /** Keep the Latin word as typed. A late native commit must not reset the restored pinyin. */
    internal fun finishEnglishForSwitch(switchEpoch: Long): String? {
        if (!englishKeyboardActive) return null
        val word = appliedHostComposition()?.takeIf { it.isNotEmpty() } ?: return null
        // Short fallback for native notifications outside the synchronous engine call.
        englishEcho = EnglishEcho(word, inputSessionId, switchEpoch,
            android.os.SystemClock.uptimeMillis() + 600, switching = true)
        finishComposing()
        hostComposition.latestPanelPreedit = ""
        // An immediate tap on the new layout may already have its own local spelling.
        if (keyDispatchEpoch == switchEpoch) inputView?.clearModeSpelling()
        return word
    }

    internal fun prepareModeReplay() {
        hostComposition.commitPreeditGuard.clear()
        PreeditLifecycle.clearEcho()
    }

    internal fun commitEnglishContraction(raw: String, text: String) {
        if (raw != appliedHostComposition() || !englishKeyboardActive) return
        commitWholeReading(text)
        englishEcho = EnglishEcho(raw, inputSessionId, keyDispatchEpoch, android.os.SystemClock.uptimeMillis() + 600)
        discardEngineComposition("english-contraction")
    }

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

    /** Only the already selected prefix belongs to the document. The controller owns the rest. */
    internal fun detachModeSpelling() {
        flushPendingPartialText("keyboard-switch")
        if (hostComposition.composing.isNotEmpty()) currentInputConnection?.let { ic ->
            selection.predict(hostComposition.composing.start)
            hostComposition.closeHostComposition(ic)
        }
        hostComposition.latestPanelPreedit = ""
        hostComposition.forgetRemainder()
        hostComposition.resetComposingState()
        PreeditLifecycle.onCompositionClosed()
        inputView?.clearModeSpelling()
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

    private val rotationRestart = RotationRestart()
    private var rotatingEditor: EditorInfo? = null

    private fun rotationEditor(info: EditorInfo?, start: Int, end: Int): RotationRestart.Editor? {
        val view = inputView ?: return null
        if (info == null || currentInputConnection == null || view.isDisposed || !isInputViewShown ||
            !editorActive || inputIdle || serviceDestroyed || translator != null || start != end ||
            PasswordFieldPolicy.isPassword(info) || !inputDeviceMgr.isVirtualKeyboard) return null
        return RotationRestart.Editor(currentInputBinding ?: return null, view, editorSession,
            info.packageName ?: return null, info.fieldId, info.inputType, info.imeOptions, start,
            keyDispatchEpoch, directEditGeneration)
    }

    private fun endRotation() {
        rotationRestart.clear()
        rotatingEditor = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        UiTiming.measure("ime.configChanged", 16L) {
            val previous = lastConfiguration
            val changes = previous?.diff(newConfig) ?: -1
            val paletteOnly = previous != null && (changes and ActivityInfo.CONFIG_UI_MODE.inv()) == 0
            lastConfiguration = Configuration(newConfig)
            // Even a declared rotation can trigger RESET_NEW_CONFIGURATION on
            // Android 15. Handle geometry in the existing InputView on every SDK.
            if (!InputWindowConfiguration.handledInPlace(changes)) {
                endRotation()
                super.onConfigurationChanged(newConfig)
            } else if (previous != null && previous.orientation != newConfig.orientation &&
                previous.orientation != Configuration.ORIENTATION_UNDEFINED &&
                newConfig.orientation != Configuration.ORIENTATION_UNDEFINED) {
                endRotation()
                val cursor = selection.latest
                val owner = rotationEditor(currentInputEditorInfo, cursor.start, cursor.end)
                if (owner != null && (fullPinyinActive && modeSpelling().isNotEmpty() ||
                        !NineKeyLocalCandidates.code().isNullOrEmpty())) {
                    rotationRestart.begin(owner, SystemClock.uptimeMillis())
                }
            }
            if (!paletteOnly && editorActive && !serviceDestroyed) {
                val previousMode = compactKeyboardMode()
                startKeyboardSession(keyboardSession.host, restarting = true)
                if (previousMode != compactKeyboardMode()) applyKeyboardMode()
                else if (isInputViewShown) configureInputWindow()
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
                hostComposition.highlightColor = styledColor(android.R.attr.colorAccent).alpha(0.4f)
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

    private val keyboardSession = CompactKeyboardSession()
    private var appsRevision = 0
    private var sizeRevision = 0
    private var layoutRevision = CompactKeyboard.layoutRevision
    private var stopObservingKeyboard: (() -> Unit)? = null
    internal fun compactKeyboardMode() = keyboardSession.mode
    fun tabletSmallKeyboardMode(): Boolean = compactKeyboardMode() == CompactKeyboard.Mode.FLOATING

    private fun autoFloat(host: String?) =
        CompactKeyboard.autoFloat(host, FloatingAutoWindow.isWindowedHost(this))

    private fun startKeyboardSession(host: String?, restarting: Boolean) {
        keyboardSession.start(host, restarting, CompactKeyboard.mode(), autoFloat(host))
        CompactKeyboard.applySplit(compactKeyboardMode() == CompactKeyboard.Mode.HANDED)
    }

    private fun onKeyboardPreferencesChanged() {
        if (serviceDestroyed) return
        if (sizeRevision != CompactKeyboard.sizeRevision) {
            sizeRevision = CompactKeyboard.sizeRevision
            inputView?.takeUnless { it.isDisposed }?.applyFloatingSizeLock(CompactKeyboard.sizeLocked())
            return
        }
        val revision = CompactKeyboard.appsRevision
        keyboardSession.preferencesChanged(CompactKeyboard.mode(), revision != appsRevision,
            editorActive && autoFloat(keyboardSession.host))
        appsRevision = revision
        if (layoutRevision != CompactKeyboard.layoutRevision) {
            layoutRevision = CompactKeyboard.layoutRevision
            CompactKeyboard.applySplit(compactKeyboardMode() == CompactKeyboard.Mode.HANDED)
            if (inputView != null) {
                requireFullKeyRefresh = true
                keyRefreshHandler.removeCallbacks(refreshBoundKeys)
                keyRefreshHandler.post(refreshBoundKeys)
            }
            return
        }
        applyKeyboardMode()
    }

    internal fun selectCompactKeyboard(mode: CompactKeyboard.Mode) {
        if (!editorActive || serviceDestroyed) return
        if (keyboardSession.selectForEditor(mode)) applyKeyboardMode()
        else CompactKeyboard.select(mode)
    }

    internal fun restoreFullKeyboard() = selectCompactKeyboard(CompactKeyboard.Mode.FULL)

    private fun applyKeyboardMode(starting: Boolean = false) {
        val mode = compactKeyboardMode()
        CompactKeyboard.applySplit(mode == CompactKeyboard.Mode.HANDED)
        val changed = inputView?.takeUnless { it.isDisposed }?.applyKeyboardMode(mode, CompactKeyboard.side()) == true
        if (starting || changed) configureInputWindow()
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
        insets.compute(outInsets, inputView, decorView, virtual, tabletSmallKeyboardMode())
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
        sessionLifecycle.activate()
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
                refreshLanguagePolicy(currentInputEditorInfo)
                postFcitxJob {
                    if (languagePolicy.acceptsSubtype(im)) activateIme(im)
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
                if (languagePolicy.acceptsSubtype(im)) activateIme(im)
            }
        }
    }

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        rotatingEditor = null
        if (rotationRestart.armed && rotationRestart.take(restarting,
                rotationEditor(attribute, attribute.initialSelStart, attribute.initialSelEnd),
                SystemClock.uptimeMillis())) {
            // The visible keyboard and engine still own this composition. A fresh
            // start below would clear local nine-key state and focus out pinyin.
            rotatingEditor = attribute
            lastCursorAnchorInfo = null
            return
        }
        undo.dropRecovery()
        liveOutput?.abandon()
        liveOutput = null
        endTranslation()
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
        englishPrefix.clear()
        revisions.editorChanged()
        undo.commitHistory.clear()
        // 三.4: a new editor is a new ranking bucket, and nothing from the previous one applies.
        undo.learning.start(attribute.packageName)
        undo.resetPress()
        lastCursorAnchorInfo = null
        clearEditor.dismiss()
        // update selection as soon as possible
        // sometimes when restarting input, onUpdateSelection happens before onStartInput, and
        // initialSel{Start,End} is outdated. but it's the client app's responsibility to send
        // right cursor position, try to workaround this would simply introduce more bugs.
        selection.resetTo(attribute.initialSelStart, attribute.initialSelEnd)
        hostComposition.resetComposingState()
        // Requirement: a new editor starts from an empty preedit; the previous editor's letters
        // (and any render still in flight for them) belong to a dead generation.
        PreeditLifecycle.onInputStart()
        val flags = CapabilityFlags.fromEditorInfo(attribute)
        learningEvidence.startSession()
        capabilityFlags = flags
        inputDeviceMgr.onStartInput(attribute)
        startKeyboardSession(attribute.packageName, restarting)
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
            if (restarting) {
                // when input restarts in the same editor, focus out to clear previous state
                focus(false)
                // try focus out before changing CapabilityFlags,
                // to avoid confusing state of different text fields
            }
            // EditorInfo can be different in onStartInput and onStartInputView,
            // especially in browsers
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
        val sameRotation = restarting && rotatingEditor === info
        rotatingEditor = null
        if (sameRotation && !inputIdle && editorActive && inputView?.isDisposed == false) {
            configureInputWindow()
            return
        }
        // G61 观测起点：从收到 onStartInputView 到第一帧可打字的完整跨度。
        val startupRequested = SystemClock.elapsedRealtime()
        if (pendingResumeView) {
            pendingResumeView = false
            window?.window?.decorView?.postDelayed({ runCatching { requestShowSelf(0) } }, 120L)
        }
        characterAction(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.WELCOME)
        // 冷启动的大头：整棵键盘视图的膨胀（26 键/九键由 prefs 决定）+ 窗口几何。
        UiTiming.measure("ime.startup.${StartupWorkPolicy.Task.ENSURE_VIEW.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
            // Browsers can change host metadata between startInput and startInputView.
            startKeyboardSession(info.packageName, restarting = true)
            ensureLiveInputView()
            applyKeyboardMode(starting = true)
        }
        val displayRequested = SystemClock.elapsedRealtime()
        val displaySession = editorSession
        val displayConnection = currentInputConnection
        val syntheticTimingEditor = BuildConfig.DEBUG && info.packageName == "org.fcitx.v058fixture"
        sessionLifecycle.activate()
        // 首次打字延迟 trace：键盘第一次真正显示（首键之前的最后一站）。
        StartupTrace.markOnce("ime.firstInputView")
        // 三.4: EditorInfo can differ between onStartInput and onStartInputView (browsers), so the
        // bucket is refreshed here as well.
        undo.learning.setPackage(currentInputEditorInfo?.packageName)
        val uid = currentInputBinding?.uid
        val pkg = uid?.let { pkgNameCache.forUid(it) }
        val flags = languagePolicy.engineFlags(capabilityFlags, info.imeOptions)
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
            // Recording the UI observation must not keep queued keys waiting for the main looper.
            this@FcitxInputMethodService.lifecycleScope.launch(Dispatchers.Main) {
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
        if (hostComposition.composing.isEmpty()) {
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
        if (hostComposition.composing.contains(newSelStart)) {
            if (ignoreSystemCursor) return
            // fcitx cursor position is relative to client preedit (composing text)
            val position = newSelStart - hostComposition.composing.start
            // move fcitx cursor when cursor position changed
            if (position != hostComposition.composingText.cursor) {
                // cursor in InvokeActionEvent counts by "UTF-8 characters"
                val codePointPosition = hostComposition.composingText.codePointCountUntil(position)
                postFcitxJob {
                    if (!cursorIsCurrent() || updateIndex != cursorUpdateIndex) return@postFcitxJob
                    Timber.d("handleCursorUpdate: move fcitx cursor to $codePointPosition")
                    moveCursor(codePointPosition)
                }
            }
        } else {
            Timber.d("handleCursorUpdate: focus out/in")
            hostComposition.resetComposingState()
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

    fun finishComposing() = hostComposition.finishComposing()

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
        endRotation()
        undo.dropRecovery()
        endTranslation()
        // 三.4 SWITCHED: keyboard dismissed with candidates still on screen — none was wanted.
        undo.learning.noteSwitchAway()
        // 收键盘前把部分提交暂存的字补落屏：窗口一关 currentInputConnection 就没了，暂存字会丢。
        runCatching { flushPendingPartialText("window-hidden") }
        // Requirement: switching apps must not leave the previous editor's pinyin behind. The
        // host keeps its own composing text, so clear it explicitly instead of relying on the
        // next onStartInput, which may never come for the editor the user left.
        runCatching {
            currentInputConnection?.let { hostComposition.closeHostComposition(it) }
            NineKeyLocalCandidates.clear()
        }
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

    private fun resetCachedInputStateAsync() {
        lifecycleScope.launch(Dispatchers.Default) {
            runCatching { fcitx.runOnReady { resetCachedInputState() } }
                .onFailure { timber.log.Timber.w(it, "Cached input state reset deferred") }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        endRotation()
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

        // Cached metadata only: safe to touch from the caller thread.
        // Never block the caller (main) thread on the engine: closing the IME used to wait here.
        resetCachedInputStateAsync()
        inputView?.finishInput()
        endVoiceCaptureForeground()
        decorLocationUpdated = false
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
        showingDialog?.dismiss()
    }

    override fun onFinishInput() {
        endRotation()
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
        // Same as onWindowHidden: drop the host's composing text when focus moves to another app.
        runCatching {
            currentInputConnection?.let { hostComposition.closeHostComposition(it) }
            NineKeyLocalCandidates.clear()
        }
        hostComposition.resetEnginePreedit("finish-input")
        PreeditLifecycle.onInputFinish()
        learningEvidence.endSession()
        DraftRecoveryStore.clear(this)
        sessionLifecycle.finish()
        englishPrefix.clear()
        revisions.editorChanged()
        undo.commitHistory.clear()
        keyboardSession.finish(CompactKeyboard.mode())
        // Cached metadata only: safe to touch from the caller thread.
        // Never block the caller (main) thread on the engine: closing the IME used to wait here.
        resetCachedInputStateAsync()
        clearEditor.dismiss()
        inputView?.finishInput()
        endVoiceCaptureForeground()
        Timber.d("onFinishInput")
        capabilityFlags = CapabilityFlags.DefaultFlags
    }

    override fun onUnbindInput() {
        endRotation()
        learningEvidence.endSession()
        keyboardSession.finish(CompactKeyboard.mode())
        sessionLifecycle.finish()
        hardwareKeys.clear()
        cursorUpdateIndex = 0
        // currentInputBinding can be null on some devices under some special Multi-screen mode
        val uid = currentInputBinding?.uid ?: return
        Timber.d("onUnbindInput: uid=$uid")
        val epoch = sessionLifecycle.epoch
        fcitx.runIfReady {
            if (sessionLifecycle.canDeactivate(epoch)) deactivate(uid)
        }
    }

    private var delayedQueryTrim: kotlinx.coroutines.Job? = null

    private fun releaseRebuildableCaches() {
        val pendingPressure = delayedQueryTrim?.isActive == true
        delayedQueryTrim?.cancel()
        InputCachePolicy.releaseIdle(pendingPressure)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        InputCachePolicy.onTrim(level, { pressure ->
            if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && isInputViewShown) {
                if (delayedQueryTrim?.isActive != true) {
                    val requested = SystemClock.uptimeMillis()
                    delayedQueryTrim = lifecycleScope.launch {
                        while (true) {
                            val delayMs = org.fcitx.fcitx5.android.input.candidates.CandidateWarmup.afterTrimDelay(requested)
                            if (delayMs == 0L) break
                            kotlinx.coroutines.delay(delayMs)
                        }
                        InputCachePolicy.releaseQueries(pressure)
                    }
                }
            } else {
                val requested = pressure || delayedQueryTrim?.isActive == true
                delayedQueryTrim?.cancel()
                InputCachePolicy.releaseQueries(requested)
            }
        }) { StorageBudget.enforceAsync(this) }
    }

    override fun onDestroy() {
        delayedQueryTrim?.cancel()
        endTranslation()
        learningEvidence.endSession()
        sessionLifecycle.destroy()
        stopObservingKeyboard?.invoke()
        stopObservingKeyboard = null
        FcitxDaemon.removeClientsChangedListener(onEngineClientsChanged)
        inputView?.finishInput()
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
        FcitxInputEventObservers.remove(captureOrigin)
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
