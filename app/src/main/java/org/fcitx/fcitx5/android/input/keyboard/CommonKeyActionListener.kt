/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.keyboard

import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.utils.StaleEditGuard
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.data.keycustom.KeyCommands
import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.candidates.horizontal.PinyinSpace
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener.BackspaceSwipeState.Reset
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener.BackspaceSwipeState.Selection
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener.BackspaceSwipeState.Stopped
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.CommitAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.DeleteSelectionAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.FcitxKeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.LangSwitchAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.LangSwitchLongAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.LangSwitchShortAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.LocalCandidateAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.MoveSelectionAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.PickerSwitchAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.CalculatorAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.ClipboardAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.HandwritingAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.LinkAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.StatusAreaAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.ShowInputMethodPickerAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.SymAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.UndoLastCommitAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.VoiceAction
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.utils.switchToNextIME
import org.fcitx.fcitx5.android.utils.toast
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import org.mechdancer.dependency.manager.must

class CommonKeyActionListener :
    UniqueComponent<CommonKeyActionListener>(), Dependent, ManagedHandler by managedHandler() {

    enum class BackspaceSwipeState {
        Stopped, Selection, Reset
    }

    private val context by manager.context()
    private val fcitx by manager.fcitx()
    private val service by manager.inputMethodService()
    private val preeditState: PreeditEmptyStateComponent by manager.must()
    private val horizontalCandidate: HorizontalCandidateComponent by manager.must()
    private val windowManager: InputWindowManager by manager.must()
    private val modes: InputModeController by manager.must()
    private val bar: KawaiiBarComponent by manager.must()

    private var lastPickerType by AppPrefs.getInstance().internal.lastPickerType

    /** Digits on the number page arrive as ASCII or keypad syms; other keys return null. */
    private fun digitForSym(sym: Int): Char? = NumberPageDigits.digitForSym(sym)

    private fun isNumberPage(): Boolean =
        windowManager.currentInputWindow is PickerWindow ||
            (windowManager.currentInputWindow as? KeyboardWindow)?.currentLayoutName == NumberKeyboard.Name

    private val kbdPrefs = AppPrefs.getInstance().keyboard

    private val langSwitchKeyBehavior by kbdPrefs.langSwitchKeyBehavior

    private var backspaceSwipeState = Stopped
    private var originalStart = -1
    private var originalEnd = -1
    private var gestureOwner = -1L
    private var gestureMovement = -1L
    private var gestureConnection: android.view.inputmethod.InputConnection? = null

    // there should be a new fcitx API for this
    /**
     * Commit-and-reset shared by the send key and the commit (space/enter) paths.
     *
     * A Chinese engine keeps buffering Latin letters as pinyin keys: typing `KFC` and pressing
     * the send/enter key must output `KFC`, not the first candidate for `kfc` (开发出). Only a
     * real Chinese composition falls back to the candidate panel.
     */
    private suspend fun FcitxAPI.commitAndReset() {
        val typed = clientPreeditCached.toString().ifEmpty { inputPanelCached.preedit.toString() }
        val englishEngine = modes.currentMode == InputModeController.Mode.ENGLISH ||
            inputMethodEntryCached.uniqueName == "keyboard-us"
        if (englishEngine) {
            service.finishComposing()
        } else if (inputMethodEntryCached.languageCode.startsWith("zh")) {
            when {
                isAsciiTypedText(typed) -> service.commitDirectText(typed.trim())
                typed.isNotEmpty() -> select(0)
            }
        } else {
            service.finishComposing()
        }
        reset()
    }

    /** Letters, digits and inner separators typed on the Latin part of the keyboard. */
    private fun isAsciiTypedText(text: String): Boolean = SpaceCommitDecision.isAsciiText(text)

    /**
     * #34: the visually first candidate is the highlighted one until the candidate bar exposes a
     * real selection. A keyboard-local chip carries a negative native index and is committed by
     * [NineKeyLocalCandidates]; its preedit is null once the strip only shows post-commit
     * predictions, which must not swallow a plain space.
     */
    private fun highlightedLocalCandidate(): String? {
        if (NineKeyLocalCandidates.preedit() == null) return null
        horizontalCandidate.flushStripForSpace()
        val adapter = horizontalCandidate.adapter
        val index = adapter.nativeIndices.getOrNull(0) ?: return null
        if (index >= 0 || index == NineKeyLocalCandidates.PLACEHOLDER_INDEX) return null
        return adapter.candidates.getOrNull(0)?.takeIf { it.isNotBlank() }
            ?.let { horizontalCandidate.nineKeySelection(index, it) }
    }

    /** Native engine index of the first strip chip, or null when it is a local/placeholder chip. */
    private fun highlightedEngineCandidate(): Int? =
        SpaceCommitDecision.engineCandidateIndex(
            horizontalCandidate.adapter.nativeIndices.getOrNull(0)
        )

    /** Order edits after queued keystrokes and never resolve a different field on return. */
    private fun runEditCommand(id: String) {
        val ic = service.currentInputConnection ?: return
        val session = service.inputSessionId
        val movement = service.directEditGeneration
        fun current() = StaleEditGuard.allows(session, service.inputSessionId, ic, service.currentInputConnection,
            movement, service.directEditGeneration, service.isInputViewShown)
        if (!current()) return
        val editorAction = KeyCommands.editorAction(id, service.currentInputEditorInfo?.imeOptions ?: 0)
        val keyboard = windowManager.getEssentialWindow(KeyboardWindow) as KeyboardWindow
        val paste = if (id == KeyCommands.PASTE) {
            val item = runCatching {
                context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
                    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            }.getOrNull()
            if (item == null || (item.text.isNullOrEmpty() && item.uri == null)) {
                context.toast(R.string.hy_empty)
                return
            }
            item.text?.toString()?.takeIf { it.isNotEmpty() }
        } else null
        service.postFcitxJob {
            val native = clientPreeditCached.isNotEmpty() || inputPanelCached.preedit.isNotEmpty()
            val resetEngine = withContext(Dispatchers.Main.immediate) {
                if (!current()) return@withContext false
                val local = keyboard.pendingEditText
                if (id == KeyCommands.UNDO) {
                    if (!native && local == null && service.undoLastCommit()) keyboard.resetAfterEditorCommand()
                    return@withContext false
                }
                val composing = native || service.draftComposing()
                if (id != KeyCommands.CLEAR) service.finishBoundComposition(ic, local)
                keyboard.resetAfterEditorCommand()
                horizontalCandidate.onHostCommit()
                when (id) {
                    KeyCommands.CLEAR -> {
                        if (!service.clearBoundEditor(ic, ::current) && current())
                            context.toast(R.string.i18n_input_clear_editor_unsupported)
                    }
                    KeyCommands.NEWLINE -> service.commitText("\n")
                    KeyCommands.SELECT_ALL -> service.selectAllBoundText(ic)
                    KeyCommands.PASTE -> if (!service.pasteBoundText(ic, paste)) context.toast(R.string.hy_empty)
                    else -> if (editorAction != null && current() && !service.performBoundAction(ic, editorAction))
                        context.toast(R.string.keymap_edit_unsupported)
                }
                composing || id == KeyCommands.CLEAR
            }
            if (resetEngine && session == service.inputSessionId && ic === service.currentInputConnection) {
                // A bare reset may commit the discarded pinyin back into the cleared editor.
                sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                reset()
            }
        }
    }

    internal fun dispatchBinding(binding: org.fcitx.fcitx5.android.data.keycustom.KeyBinding): Boolean {
        val action = org.fcitx.fcitx5.android.input.keycustom.KeyBindings.action(binding)
        if (action != null) listener.onKeyAction(action, KeyActionListener.Source.Keyboard)
        return action != null || binding is org.fcitx.fcitx5.android.data.keycustom.KeyBinding.Off
    }

    internal fun holdButton(id: String): Boolean {
        if (id == ToolbarLayout.COMPACT_ID) {
            bar.compactKeyboard(hold = true)
            return true
        }
        if (id == ToolbarLayout.NIGHT_ID) {
            bar.chooseAppearance()
            return true
        }
        val action = org.fcitx.fcitx5.android.data.keycustom.BarBindings.default(id)
        KeyCustomizer.actionFor(action)?.let { listener.onKeyAction(it, KeyActionListener.Source.Keyboard) }
        return true
    }

    val listener: KeyActionListener by lazy {
        KeyActionListener { action, source ->
            // 任何真实按键都意味着上一轮提交已经结束：解除回显守卫（否则重打同一串拼音时候选条
            // 会被整条吞掉），并推进代际让排队的 Escape/reset 不再执行。
            if (action !is FcitxKeyAction) service.searchKeys.flush()
            val pinyinGesture = (action is KeyAction.BackspaceGestureStartAction || action is DeleteSelectionAction) &&
                source == KeyActionListener.Source.Keyboard && modes.currentMode == InputModeController.Mode.PINYIN
            val beforeDispatch = service.keyDispatchEpoch
            val tapRelease = service.noteKeyDispatched(
                action !is KeyAction.LayoutSwitchAction,
                backspaceDown = pinyinGesture && action is KeyAction.BackspaceGestureStartAction,
                stationaryUp = pinyinGesture && action is DeleteSelectionAction && action.totalCnt == 0 &&
                    backspaceSwipeState == Stopped
            )
            // Inspect the visible full-reading ticket before a space clears the spelling preview.
            val pinyinSpace = if (action is SymAction && action.sym.sym == FcitxKeyMapping.FcitxKey_space &&
                modes.currentMode == InputModeController.Mode.PINYIN)
                horizontalCandidate.handlePinyinSpace(beforeDispatch) else PinyinSpace.STRIP
            if (pinyinSpace == PinyinSpace.PENDING_WORD) return@KeyActionListener
            val erasedUnsent = action === backspaceTap && source == KeyActionListener.Source.Keyboard &&
                modes.currentMode == InputModeController.Mode.PINYIN && service.eraseUnsentLetter()
            // A stationary release is bookkeeping. Clearing here seeds every following
            // backspace from the same lagging panel, undoing the earlier previews.
            if (action is FcitxKeyAction || action is SymAction || (action is DeleteSelectionAction && !tapRelease) ||
                action is KeyAction.LayoutSwitchAction || action is MoveSelectionAction) {
                horizontalCandidate.onTypingKey((action as? FcitxKeyAction)?.act,
                    backspace = action is SymAction && action.sym.sym == FcitxKeyMapping.FcitxKey_BackSpace &&
                        action.states == KeyStates.Virtual && modes.currentMode == InputModeController.Mode.PINYIN,
                    erasedUnsent = erasedUnsent)
            }
            if (service.currentInputConnection != null &&
                (action is FcitxKeyAction || action is SymAction || action is CommitAction)) {
                org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.inputTyping()
            }
            when (action) {
                KeyAction.SendAction -> {
                    val owner = service.inputSessionId
                    val generation = service.directEditGeneration
                    val connection = service.currentInputConnection
                    if (connection != null) service.postFcitxJob {
                        if (owner != service.inputSessionId || generation != service.directEditGeneration ||
                            connection !== service.currentInputConnection) return@postFcitxJob
                        commitAndReset()
                        service.lifecycleScope.launch {
                            if (owner == service.inputSessionId && connection === service.currentInputConnection &&
                                !connection.performEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEND)) {
                                android.widget.Toast.makeText(context, "当前应用未响应发送操作", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                is FcitxKeyAction -> service.searchKeys.dispatch(action)
                is SymAction -> {
                    if (erasedUnsent) return@KeyActionListener
                    val owner = service.inputSessionId
                    val connection = service.currentInputConnection
                    // A stale strip must not pick a prefix chip, reuse its native
                    // index or turn the incoming pinyin into a literal Latin commit.
                    val spacePressed = action.sym.sym == FcitxKeyMapping.FcitxKey_space && pinyinSpace != PinyinSpace.ENGINE
                    // #34: the candidate strip has no separate highlight state yet (the
                    // candidate-bar work owns it), so the visually first chip is treated as the
                    // highlighted candidate. Keyboard-local chips render first and must be
                    // committed on the main thread, before the key action repaints the strip.
                    val localChip =
                        if (spacePressed && modes.currentMode != InputModeController.Mode.ENGLISH)
                            highlightedLocalCandidate() else null
                    val committedLocalChip =
                        connection != null && ((localChip != null && NineKeyLocalCandidates.commit(localChip)) ||
                            (spacePressed && modes.currentMode == InputModeController.Mode.PINYIN &&
                                NineKeyLocalCandidates.preedit() == null && horizontalCandidate.selectLocalPinyinHead()))
                    if (!committedLocalChip) {
                        val engineCandidate =
                            if (spacePressed) highlightedEngineCandidate() else null
                        if (connection != null) service.postFcitxJob {
                            if (owner != service.inputSessionId || connection !== service.currentInputConnection) return@postFcitxJob
                            if (action.sym.sym == FcitxKeyMapping.FcitxKey_BackSpace &&
                                action.states == KeyStates.Virtual && modes.currentMode == InputModeController.Mode.PINYIN &&
                                service.backspacePartialRemainder(this, owner, connection)
                            ) return@postFcitxJob
                            val typed = clientPreeditCached.toString().ifEmpty { inputPanelCached.preedit.toString() }
                            val chinese = inputMethodEntryCached.languageCode.startsWith("zh") &&
                                modes.currentMode != InputModeController.Mode.ENGLISH
                            val digit = if (chinese && typed.isNotEmpty() && isNumberPage()) {
                                digitForSym(action.sym.sym)
                            } else null
                            if (digit != null) {
                                // 1.2: a digit pressed on the number page while a pinyin composition
                                // exists commits the literal digit and keeps the number page open.
                                service.commitDirectText(digit.toString())
                                sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                            } else if (chinese && action.sym.sym == FcitxKeyMapping.FcitxKey_Return &&
                                isAsciiTypedText(typed)
                            ) {
                                // Return on a Latin buffer commits the letters (KFC), never the first
                                // pinyin candidate (开发出); Escape then drops the engine composition.
                                service.commitDirectText(typed.trim())
                                sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                            } else if (chinese && spacePressed) {
                                // #34: a space with a highlighted candidate commits that candidate.
                                // The strip order is authoritative, not the engine's index 0 (pinned
                                // and hidden words can reorder it). With no candidate, Latin text is
                                // committed literally; otherwise the space keeps its engine meaning.
                                when (SpaceCommitDecision.decide(null, engineCandidate, typed, chinese)) {
                                    SpaceCommitDecision.Target.ENGINE_CANDIDATE ->
                                        select(requireNotNull(engineCandidate))
                                    SpaceCommitDecision.Target.LITERAL_TEXT -> {
                                        service.commitDirectText(typed.trim())
                                        sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                                    }
                                    else -> sendKey(action.sym, action.states)
                                }
                            } else {
                                sendKey(action.sym, action.states)
                            }
                        }.also { job ->
                            if (action === backspaceTap && source == KeyActionListener.Source.Keyboard &&
                                modes.currentMode == InputModeController.Mode.PINYIN)
                                service.trackBackspace(owner, connection, job)
                        }
                    }
                }
                is CommitAction -> {
                    // Native preedit completion and the Main-thread commit are two queued steps.
                    // Capture ownership now, never resolve a new editor for a delayed key action.
                    val owner = service.inputSessionId
                    val editGeneration = service.directEditGeneration
                    val connection = service.currentInputConnection
                    val arithmeticToken = if (action.text == "=") service.arithmeticInputEpoch() else null
                    if (connection != null) service.postFcitxJob {
                        if (owner != service.inputSessionId || editGeneration != service.directEditGeneration ||
                            connection !== service.currentInputConnection) return@postFcitxJob
                        commitAndReset()
                        service.lifecycleScope.launch {
                            if (owner == service.inputSessionId && editGeneration == service.directEditGeneration &&
                                connection === service.currentInputConnection && service.isInputViewShown) {
                                service.commitDirectText(action.text, arithmeticToken)
                            }
                        }
                    }
                }
                is LocalCandidateAction -> service.commitLocalCandidate(action.text, action.remainingDigits)
                is ClipboardAction -> ContextCompat.getMainExecutor(service).execute {
                    windowManager.attachWindow(org.fcitx.fcitx5.android.input.clipboard.ClipboardWindow())
                }
                // The punctuation popup's voice cell behaves exactly like the microphone button in
                // the candidate bar: it opens the inline row instead of the full voice window.
                is VoiceAction -> bar.showVoicePanel()
                // Tools that the comma key's long-press menu can pin. Each one is the same entry
                // point as the corresponding candidate-bar button, so both stay in sync.
                is KeyAction.ToolAction -> when (KeyCommands.target(action.id)) {
                    KeyCommands.SETTINGS -> bar.runLiftTool("settings")
                    "penguin" -> bar.runCustomCharacter()
                    ToolbarLayout.NIGHT_ID, ToolbarLayout.IME_SETTINGS_ID, ToolbarLayout.COMPACT_ID ->
                        bar.runLiftTool(action.id)
                    KeyCommands.SCRIPT -> service.postFcitxJob {
                        statusArea().firstOrNull { it.icon.startsWith("fcitx-chttrans") }?.let { activateAction(it.id) }
                    }
                    "layout" -> modes.toggleLayout()
                    "pair" -> modes.chooseChinesePair()
                    "translation" -> service.toggleTranslation()
                    "ink-mode" -> modes.toggleHandwritingSurface()
                    "typing" -> modes.typingOnly()
                    "theme" -> org.fcitx.fcitx5.android.utils.AppUtil.launchMainToThemeList(context)
                    "handwriting" -> if (modes.handwritingAdded() &&
                        !org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow.isPassword(service.currentInputEditorInfo)) {
                        modes.requestHandwriting()
                    }
                    else -> when {
                        KeyCommands.isEdit(action.id) -> runEditCommand(action.id)
                        action.id.startsWith(KeyCommands.MODE_PREFIX) ->
                            modes.selectEnabledKeyboard(action.id.removePrefix(KeyCommands.MODE_PREFIX))
                        action.id.startsWith("lift:") -> bar.runLiftTool(action.id.substring(5))
                        else -> Unit
                    }
                }
                is CalculatorAction -> modes.calculator()
                is HandwritingAction -> modes.select(InputModeController.Mode.HANDWRITING)
                is LinkAction -> org.fcitx.fcitx5.android.utils.AppUtil
                    .launchMainToClipboardSync(service)
                is StatusAreaAction -> windowManager.attachWindow(
                    org.fcitx.fcitx5.android.input.status.StatusAreaWindow()
                )
                is LangSwitchShortAction -> {
                    modes.nextShort()
                }
                is LangSwitchLongAction -> {
                    modes.picker()
                }
                is LangSwitchAction -> {
                    modes.nextShort()
                }
                is ShowInputMethodPickerAction -> modes.picker()
                is KeyAction.BackspaceGestureStartAction -> {
                    // U5: a fresh backspace press starts a new delete gesture; a guard left by a
                    // previous long-press undo must not swallow this press.
                    service.resetUndoCommitGuard()
                    backspaceSwipeState = Stopped
                    originalStart = service.currentInputSelection.start
                    originalEnd = service.currentInputSelection.end
                    gestureOwner = service.inputSessionId
                    gestureMovement = service.directEditGeneration
                    gestureConnection = service.currentInputConnection
                }
                is KeyAction.CancelBackspaceGestureAction -> {
                    try {
                        if (backspaceSwipeState == Selection) {
                            service.restoreGestureSelection(gestureOwner, gestureMovement, gestureConnection, originalStart, originalEnd)
                        }
                    } finally {
                        backspaceSwipeState = Stopped
                        gestureConnection = null
                    }
                }
                is KeyAction.ClearAllTextAction -> {
                    backspaceSwipeState = Stopped
                    service.confirmClearEditor(context, originalStart, originalEnd)
                }
                is MoveSelectionAction -> {
                    when (backspaceSwipeState) {
                        Stopped -> {
                            backspaceSwipeState = if (
                                preeditState.isEmpty &&
                                horizontalCandidate.adapter.total <= 0 // total is -1 on initialization
                            ) {
                                service.applySelectionOffset(action.start, action.end)
                                Selection
                            } else {
                                Reset
                            }
                        }
                        Selection -> {
                            service.applySelectionOffset(action.start, action.end)
                        }
                        Reset -> {}
                    }
                }
                is DeleteSelectionAction -> {
                    when (backspaceSwipeState) {
                        Stopped -> {}
                        Selection -> service.deleteSelection()
                        Reset -> if (action.totalCnt < 0) { // swipe left
                            val owner = service.inputSessionId
                            val connection = service.currentInputConnection
                            if (connection != null) service.postFcitxJob {
                                if (owner == service.inputSessionId && connection === service.currentInputConnection) reset()
                            }
                        }
                    }
                    backspaceSwipeState = Stopped
                    gestureConnection = null
                    // U5: the finger is up, so the repeat burst is over; allow normal deletes again.
                    service.resetUndoCommitGuard()
                }
                is PickerSwitchAction -> {
                    // update lastSymbolType only when specified explicitly
                    val key = action.key?.also { k -> lastPickerType = k.name }
                        ?: runCatching { PickerWindow.Key.valueOf(lastPickerType) }.getOrNull()
                        ?: PickerWindow.Key.Emoji
                    ContextCompat.getMainExecutor(service).execute {
                        windowManager.attachWindow(key)
                    }
                }
                is UndoLastCommitAction -> {
                    // U5：长按退格撤回「上一次上字」。返回 false（无可撤回）时不拦截任何东西，
                    // 同一次按压的 Repeat 仍按原来的普通连删继续工作，与改前一致。
                    service.undoLastCommitAfterLongPress()
                }
                is KeyAction.DeleteBackwardWordAction -> {
                    // G35: the repeat switched to word mode. A direct word delete is only safe
                    // outside a live composition/draft and before the U5 undo consumed the press;
                    // otherwise fall back to one ordinary engine backspace for this tick.
                    if (!service.deleteWordBeforeCursorForRepeat()) {
                        val owner = service.inputSessionId
                        val connection = service.currentInputConnection
                        if (connection != null) service.postFcitxJob {
                            if (owner != service.inputSessionId ||
                                connection !== service.currentInputConnection
                            ) return@postFcitxJob
                            sendKey(KeySym(FcitxKeyMapping.FcitxKey_BackSpace), KeyStates.Virtual)
                        }
                    }
                }
                else -> {}
            }
        }
    }
}

/**
 * #34: the space key commits the highlighted candidate when the strip has one, otherwise it
 * falls back to literal text (a Latin buffer) or the engine's normal space handling. Pulled out
 * of the listener so the JVM unit tests can pin the precedence without an Android runtime.
 */
internal object SpaceCommitDecision {
    enum class Target { LOCAL_CHIP, ENGINE_CANDIDATE, LITERAL_TEXT, PLAIN_SPACE }

    /**
     * M-43: only a real native engine candidate may be committed by space. Keyboard-only aux
     * chips (spelling suggestion `✎`, whole-sentence correction `→`, emoji, format …) carry
     * negative indices, so they are never a "force replace" target. Keeping the index test here
     * makes the rule explicit and testable.
     */
    fun engineCandidateIndex(index: Int?): Int? =
        index?.takeIf { it >= 0 }

    fun decide(
        localChip: String?,
        engineCandidate: Int?,
        typed: String,
        chinese: Boolean,
    ): Target = when {
        !chinese -> Target.PLAIN_SPACE
        localChip != null -> Target.LOCAL_CHIP
        engineCandidate != null && typed.isNotEmpty() -> Target.ENGINE_CANDIDATE
        isAsciiText(typed) -> Target.LITERAL_TEXT
        else -> Target.PLAIN_SPACE
    }

    /** Same rule as the listener's Latin-buffer check; duplicated so the JVM tests stay pure. */
    fun isAsciiText(text: String): Boolean =
        text.isNotEmpty() && text.all { it.code < 0x80 } &&
            text.any { it.isLetterOrDigit() }
}
