/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.NativeInputOwnership
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.input.handwriting.InkPad
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.core.applyDoublePinyin
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.calculator.CalculatorWindow
import org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.input.preedit.PreeditReplayer
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcaster
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.input.voice.VoiceWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import org.mechdancer.dependency.manager.must
import org.fcitx.fcitx5.android.data.keycustom.BarBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyCommands
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.localizedResources

/** Source implementation of session-safe input mode switching. */
class InputModeController : UniqueComponent<InputModeController>(), Dependent,
    ManagedHandler by managedHandler() {
    enum class Mode { PINYIN, ENGLISH, HANDWRITING }
    private val context by manager.context()
    private val service by manager.inputMethodService()
    private val fcitx by manager.fcitx()
    private val windows: InputWindowManager by manager.must()
    private val bar: org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent by manager.must()
    private val broadcaster: InputBroadcaster by manager.must()
    internal var closeHandwritingOnKeyboard: (() -> Unit)? = null
    internal var suspendInk: (() -> InkPad.Resume?)? = null
    private var pausedInk: InkPad.Resume? = null
    internal fun resumeInk(): InkPad.Resume? {
        val saved = pausedInk ?: return null
        pausedInk = null
        return saved.takeIf { sessionActive }
    }
    private var mode = Mode.PINYIN
    private var directMode: KeyboardMode? = null
    private var doubleMode: KeyboardMode? = null
    private var nineKey = false

    /**
     * M-70 模式契约：`language-page-keyboards` 是 selectedId 的唯一真相，
     * 旧 `input-tools.mode` 只是由 [KeyboardModeStore.select] 输出的兼容投影。
     */
    private val selectionStore get() = service.keyboardModes

    /**
     * M-70 编辑器契约：所有异步动作在发起时固定 session/revision/layout，
     * 返回时三项都匹配才允许落地。
     */
    private val editor = EditorStateContract(
        editorSession = { service.inputSessionId },
        compositionRevision = { revision },
        layoutMode = { layoutKey() },
    )

    /** M-70 编辑器契约的 layout 部分：模式 + 26/9；布局一变，旧回调全部过期。 */
    private fun layoutKey(): String = "${mode.name}:${directMode?.id.orEmpty()}:$nineKey:${doubleMode?.id.orEmpty()}"
    private val drafts = KeyboardDrafts()
    private fun activeNineKey() =
        (windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow).activeKeyboard as? NineKeySentenceKeyboard

    private fun currentCode(): String = when {
        mode != Mode.PINYIN -> ""
        nineKey -> activeNineKey()?.pendingDigits().orEmpty().ifEmpty { NineKeyLocalCandidates.code().orEmpty() }
        else -> service.modeSpelling()
    }

    /** Mode the keyboard is currently in; auxiliary windows use it to match the active engine. */
    val currentMode: Mode get() = mode
    internal val fullPinyinActive: Boolean
        get() = sessionActive && mode == Mode.PINYIN && !nineKey && doubleMode == null
    private var revision = 0L
    private var sessionActive = false
    private var engineRequest: EditorRequest? = null

    private fun KeyboardMode.toMode(): Mode = when (this) {
        KeyboardMode.Pinyin26, KeyboardMode.Pinyin9, KeyboardMode.Xiaohe, KeyboardMode.Ziranma, KeyboardMode.Microsoft -> Mode.PINYIN
        KeyboardMode.Handwriting -> Mode.HANDWRITING
        KeyboardMode.Wubi, KeyboardMode.Stroke, KeyboardMode.Japanese, KeyboardMode.Korean,
        KeyboardMode.French, KeyboardMode.German, KeyboardMode.Russian, KeyboardMode.English -> Mode.ENGLISH
    }

    fun startInput(virtualKeyboard: Boolean = true) {
        pausedInk = null
        sessionActive = true
        // M-70：selectedId 是模式真相，nine_key_keyboard 只是渲染器结果。
        // 恢复时以契约里的 selectedId 为准；手写/英语才回退读渲染器标志。
        val saved = service.languagePolicy.selected
        doubleMode = saved.takeIf { it.profile != null }
        nineKey = when (saved) {
            KeyboardMode.Pinyin9 -> true
            KeyboardMode.Pinyin26, KeyboardMode.Xiaohe, KeyboardMode.Ziranma, KeyboardMode.Microsoft -> false
            else -> AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()
        }
        if (saved == KeyboardMode.Pinyin9 || saved == KeyboardMode.Pinyin26 || doubleMode != null) {
            // 两份状态若是旧版本留下的不一致，以契约修正渲染器，反向不覆盖 selectedId。
            AppPrefs.getInstance().internal.nineKeyKeyboard.setValue(nineKey)
        }
        val restored = if (!virtualKeyboard && saved == KeyboardMode.Handwriting) Mode.PINYIN else saved.toMode()
        select(
            if (service.languagePolicy.asciiOnly) Mode.ENGLISH else restored,
            false,
            preserveComposition = true,
            persistSelection = !service.languagePolicy.asciiOnly && restored == saved.toMode() &&
                service.keyboardIntent.awaiting(saved),
            direct = saved.takeIf { it.direct },
        )
    }

    fun finishInput() {
        drafts.clear()
        calculatorPreedit = ""
        calculatorPreeditState = null
        engineRequest = null
        pausedInk = null
        sessionActive = false
        (windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow).pendingPinyin = false
        revision++
        windows.attachWindow(KeyboardWindow)
    }

    private fun choice() = when (mode) {
        Mode.HANDWRITING -> InputModeCycle.Choice.HANDWRITING
        Mode.ENGLISH -> InputModeCycle.Choice.ENGLISH
        Mode.PINYIN -> if (nineKey) InputModeCycle.Choice.PINYIN_9 else InputModeCycle.Choice.PINYIN_26
    }
    fun next() = nextShort()

    /**
     * 手写是否真的可用：不仅要启用，还必须在语言页当前启用列表里
     * （M-70：先校验模式仍可用，再允许循环切过去）。
     */
    private fun handwritingAvailable() =
        modeEnabled(KeyboardMode.Handwriting) &&
            InputToolPreferences.enabled(service, InputToolPreferences.Tool.HANDWRITING)

    /** Never implicitly opt into English when a stale binding outlives its preference. */
    private fun modeEnabled(mode: KeyboardMode): Boolean =
        runCatching { mode.id in selectionStore.snapshot().enabledIds }.getOrDefault(mode != KeyboardMode.English)

    private fun choiceEnabled(choice: InputModeCycle.Choice): Boolean = when (choice) {
        InputModeCycle.Choice.PINYIN_26 -> modeEnabled(doubleMode ?: KeyboardMode.Pinyin26)
        InputModeCycle.Choice.PINYIN_9 -> modeEnabled(KeyboardMode.Pinyin9)
        InputModeCycle.Choice.HANDWRITING -> handwritingAvailable()
        InputModeCycle.Choice.ENGLISH -> modeEnabled(KeyboardMode.English)
    }

    /**
     * 跳过已从语言页移除的模式，最多绕一圈；全部不可用时保持当前项。
     * 密码框始终只允许 English（系统安全路径，不参与语言页减项）。
     */
    private fun nextEnabled(
        start: InputModeCycle.Choice,
        password: Boolean,
        step: (InputModeCycle.Choice) -> InputModeCycle.Choice,
    ): InputModeCycle.Choice {
        var candidate = step(start)
        repeat(InputModeCycle.Choice.entries.size) {
            if (password || choiceEnabled(candidate)) return candidate
            candidate = step(candidate)
        }
        return start
    }

    /** A saved key binding may outlive the keyboard's membership in the enabled list. */
    internal fun selectEnabledKeyboard(id: String) {
        if (!sessionActive || service.languagePolicy.asciiOnly || service.currentInputConnection == null ||
            HandwritingWindow.isPassword(service.currentInputEditorInfo)) return
        val keyboard = SeeseaKeyboard.ofId(id) ?: return
        if (id !in selectionStore.snapshot().enabledIds) {
            val strings = context.localizedResources()
            val message = strings.getString(R.string.i18n_m2_mode_engine_unavailable, strings.getString(keyboard.labelRes))
            Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
            return
        }
        if (keyboard != currentKeyboard()) {
            applyKeyboard(keyboard)
        } else if (mode != Mode.HANDWRITING) {
            // A number or symbol surface can cover the active mode. Reveal it without resetting composition.
            if (!windows.isMainKeyboard) windows.attachWindow(KeyboardWindow)
            switchActiveKeyboardNow()
        }
    }

    fun nextShort() {
        if (!sessionActive || service.languagePolicy.asciiOnly || service.currentInputConnection == null ||
            HandwritingWindow.isPassword(service.currentInputEditorInfo)) return
        val enabled = selectionStore.snapshot().enabledIds.filter { SeeseaKeyboard.ofId(it) != null }
        val next = InputModeCycle.shortNext(currentKeyboard().id, enabled) ?: return
        val keyboard = SeeseaKeyboard.ofId(next) ?: return
        if (keyboard != SeeseaKeyboard.HANDWRITING) {
            applyKeyboardNow(keyboard)
            return
        }
        // Keyboard ink still renders a pinyin layout. Select the pad explicitly so the
        // following globe tap advances past handwriting instead of re-entering it.
        if (handwritingAdded()) {
            InputToolPreferences.setEnabled(service, InputToolPreferences.Tool.HANDWRITING, true)
            InputToolPreferences.setHandwritingOnKeyboard(service, false)
            applyHandwriting()
        }
    }

    fun nextLong() {
        if (!sessionActive || service.languagePolicy.asciiOnly) return
        val handwriting = handwritingAvailable()
        val password = HandwritingWindow.isPassword(service.currentInputEditorInfo)
        val current = choice()
        val next = nextEnabled(current, password) {
            InputModeCycle.longNext(it, handwriting, password)
        }
        selectChoice(next)
    }

    private fun selectChoice(choice: InputModeCycle.Choice) {
        if (!choiceEnabled(choice)) {
            Log.d(javaClass.simpleName, "mode cycle skipped disabled choice=$choice")
            return
        }
        when (choice) {
            InputModeCycle.Choice.PINYIN_26 -> chooseLayout(KeyboardLayoutChoice.KEY_26)
            InputModeCycle.Choice.PINYIN_9 -> chooseLayout(KeyboardLayoutChoice.KEY_9)
            InputModeCycle.Choice.HANDWRITING -> requestHandwriting()
            InputModeCycle.Choice.ENGLISH -> applyKeyboard(SeeseaKeyboard.ENGLISH)
        }
    }

    /**
     * 键盘布局先切，别等引擎 ready：引擎激活要排队，连接/会话在弹窗关闭时可能已变，
     * 只靠后面那次 switchLayout 会出现「第一下没反应」。这里按目标直接切一次，
     * 后面同目标的调用会因 target == currentKeyboardName 变成 no-op。
     *
     * Shared by [select] and the 「输入法」popup's layout row so there is only one eager path.
     */
    private fun switchActiveKeyboardNow(restoreEditorLayout: Boolean = false): Boolean =
        runCatching {
            val keyboard = windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow
            keyboard.phoneticMode = doubleMode
            if (restoreEditorLayout) keyboard.refreshLayoutForEditor()
            else keyboard.switchLayout(TextKeyboard.Name, remember = false)
            true
        }.getOrElse {
            Log.e(javaClass.simpleName, "switch active keyboard failed", it)
            false
        }

    /**
     * 「输入法」popup → 键盘布局: apply the selected 26-key / nine-key layout.
     *
     * The pref is written before the layout switch (see [KeyboardLayoutSwitch]) so ending the
     * session mid-switch cannot resurrect the old layout. When the keyboard is in English or
     * handwriting, the normal [select] path is reused to activate pinyin; its eager switch is a
     * no-op because the layout flag is already set.
     */
    internal fun chooseLayout(target: KeyboardLayoutChoice) {
        if (!sessionActive || service.languagePolicy.asciiOnly || service.currentInputConnection == null ||
            HandwritingWindow.isPassword(service.currentInputEditorInfo)) return
        // M-70：先校验目标布局仍在本机启用列表里，已移除的 26/9 不再能被工具栏切进去。
        val targetMode = if (target.nineKey) KeyboardMode.Pinyin9 else KeyboardMode.Pinyin26
        if (!modeEnabled(targetMode)) {
            Log.d(javaClass.simpleName, "layout switch skipped disabled mode=${targetMode.id}")
            return
        }
        // The synchronous 26/9 fast path is safe only when neither layout owns a draft.
        if (doubleMode != null || engineRequest != null || mode != Mode.PINYIN ||
            currentCode().isNotEmpty() || drafts.get(service.inputSessionId, targetMode.id).isNotEmpty()) {
            changePhonetic(targetMode)
            return
        }
        // A tool or picker can still cover the keyboard when the renderer is already on
        // the requested layout. Returning to that layout must reveal the cached keyboard.
        if (mode == Mode.PINYIN && !windows.isMainKeyboard) windows.attachWindow(KeyboardWindow)
        if (mode == Mode.PINYIN && KeyboardLayoutSwitch.isNoOp(nineKey, target)) {
            publishKeyboardSelection()
            bar.refreshChineseLabel()
            return
        }
        val previousNineKey = nineKey
        var switched = true
        KeyboardLayoutSwitch.apply(
            target,
            writePreference = { nineKeyValue ->
                nineKey = nineKeyValue
                // M-70：布局变了，正在等待的引擎/窗口回调一律过期（editor 契约 layout 字段）。
                revision++
                AppPrefs.getInstance().internal.nineKeyKeyboard.setValue(nineKeyValue)
            },
            switchLayout = {
                if (mode == Mode.PINYIN) switched = switchActiveKeyboardNow()
            },
        )
        if (!switched) {
            // renderer 同步失败：回滚 nine-key 与当前中文布局，保持旧 selectedId 不动。
            nineKey = previousNineKey
            AppPrefs.getInstance().internal.nineKeyKeyboard.setValue(previousNineKey)
            revision++
            publishKeyboardSelection()
            return
        }
        publishKeyboardSelection()
        bar.refreshChineseLabel()
    }

    internal fun handwritingAdded() = selectionStore.snapshot().handwritingAdded

    fun toggleHandwritingSurface() {
        if (!sessionActive || service.languagePolicy.asciiOnly || service.currentInputConnection == null ||
            HandwritingWindow.isPassword(service.currentInputEditorInfo)) return
        // From plain typing or the dedicated pad, enter keyboard ink. From ink, open the pad.
        val onKeys = KeyCommands.nextInkOnKeys(mode == Mode.HANDWRITING, InputToolPreferences.handwritingOnKeyboard(service))
        InputToolPreferences.setEnabled(service, InputToolPreferences.Tool.HANDWRITING, true)
        InputToolPreferences.setHandwritingOnKeyboard(service, onKeys)
        // The tool can use ink without registering a keyboard or replacing the user's selection.
        select(Mode.HANDWRITING, remember = false, persistSelection = false, inkTool = true)
    }

    fun typingOnly() {
        if (!sessionActive) return
        InputToolPreferences.setHandwritingOnKeyboard(service, false)
        closeHandwritingOnKeyboard?.invoke()
        if (mode == Mode.HANDWRITING) select(Mode.PINYIN)
        bar.refreshChineseLabel()
    }

    fun select(
        requested: Mode,
        remember: Boolean = true,
        preserveComposition: Boolean = false,
        persistSelection: Boolean = remember,
        direct: KeyboardMode? = null,
        phonetic: KeyboardMode? = null,
        inkTool: Boolean = false,
    ) {
        if (!sessionActive) return
        val asciiOnly = service.languagePolicy.asciiOnly
        // ASCII is an editor override only. A picker, binding or late tool return
        // must not turn a shared US engine into a persisted English selection.
        if (asciiOnly && !preserveComposition) return
        if (!asciiOnly && requested == Mode.ENGLISH &&
            !modeEnabled(direct?.takeIf { it.direct } ?: KeyboardMode.English)) return
        if (requested == Mode.HANDWRITING && !inkTool && !handwritingAdded()) return
        if(remember && requested==Mode.HANDWRITING && !InputToolPreferences.enabled(service,InputToolPreferences.Tool.HANDWRITING)) {
            Toast.makeText(service,service.getString(R.string.i18n_m2_mode_handwriting_disabled),Toast.LENGTH_LONG).show()
            return
        }
        val onKeyboard = requested == Mode.HANDWRITING && InputToolPreferences.handwritingOnKeyboard(service)
        // Finger ink is captured on the first stroke. Keep the real typing
        // keyboard in control until then, including taps and long presses.
        val target = if (requested == Mode.HANDWRITING && (onKeyboard || HandwritingWindow.isPassword(service.currentInputEditorInfo) ||
            !InputToolPreferences.enabled(service,InputToolPreferences.Tool.HANDWRITING)))
            Mode.PINYIN else requested
        val previous = mode
        val oldId = currentKeyboard().id
        val oldPhonetic = doubleMode
        val oldNineKey = nineKey
        val switching = !preserveComposition && (previous != target ||
            (target == Mode.PINYIN && phonetic != null && phonetic.id != oldId))
        val owner = service.inputSessionId
        val leavingEnglish = switching && previous == Mode.ENGLISH && directMode == null
        val switchEpoch = service.keyDispatchEpoch
        if (leavingEnglish) service.showPendingEnglishBeforeSwitch()
        if (switching && previous == Mode.PINYIN) {
            // An unfinished engine activation still exposes the preceding layout's native cache.
            if (engineRequest == null) drafts.save(owner, oldId, currentCode())
            if (nineKey) activeNineKey()?.clearLocalSessionOnSwitch(target.name)
            service.detachModeSpelling()
        }
        if (phonetic != null) {
            doubleMode = phonetic.takeIf { it.profile != null }
            nineKey = phonetic == KeyboardMode.Pinyin9
        }
        if (previous == Mode.HANDWRITING && target != previous) pausedInk = suspendInk?.invoke()
        val previousLayoutFlag = AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()
        val oldDirect = directMode
        directMode = direct?.takeIf { target == Mode.ENGLISH && it.direct && !asciiOnly }
        mode = target
        val newId = currentKeyboard().id
        val nextMode = requireNotNull(KeyboardMode.of(newId))
        if (persistSelection && !preserveComposition && !asciiOnly) {
            service.keyboardIntent.request(service.languagePolicy.selected, nextMode)
        }
        service.expectKeyboard(nextMode)
        val restore = if (switching && target == Mode.PINYIN) drafts.get(owner, newId) else ""
        if (restore.isNotEmpty()) service.prepareModeReplay()
        val restoreNine = target == Mode.PINYIN && nineKey
        // The keyboard window resolves TextKeyboard.Name through this flag when it attaches;
        // keep it in sync before any layout switch happens.
        closeHandwritingOnKeyboard?.invoke()
        AppPrefs.getInstance().internal.nineKeyKeyboard.setValue(target == Mode.PINYIN && nineKey)
        val restoreEditorLayout = !remember && preserveComposition
        val renderer = windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow
        renderer.pendingPinyin = target == Mode.PINYIN
        if (target == Mode.PINYIN) switchActiveKeyboardNow(restoreEditorLayout)
        // M-70：一次异步切换只属于发起时的编辑器/组合/布局；返回时任何一项变了都丢弃。
        revision++
        val profile = if (target == Mode.PINYIN && !nineKey) doubleMode?.profile else null
        val request = editor.begin(EditorSurface.KEYBOARD)
        engineRequest = request
        val connection = service.currentInputConnection
        fun current() = sessionActive && editor.isCurrent(request) &&
            (target != Mode.ENGLISH || service.languagePolicy.ownsUsLayout(newId, asciiOnly)) &&
            connection != null && connection === service.currentInputConnection
        service.lifecycleScope.launch {
            try {
                var activeIme: InputMethodEntry? = null
                service.awaitFcitxJob {
                    if (!current()) return@awaitFcitxJob
                    val retainedEnglish = if (leavingEnglish) {
                        NativeInputOwnership.finishQueuedEnglish(current = ::current) {
                            service.finishEnglishForSwitch(switchEpoch)
                        }
                    } else null
                    if (!current()) return@awaitFcitxJob
                    val engine = if (target == Mode.ENGLISH) "keyboard-us" else if (profile != null) "shuangpin" else "pinyin"
                    val engineReady = (preserveComposition || (!switching && target == Mode.PINYIN)) && currentIme().uniqueName == engine
                    if (!current()) return@awaitFcitxJob
                    // The first hardware key can arrive before its candidate view is
                    // shown. Restoring that view must not erase the new composition.
                    if (!engineReady) {
                        // Native reset may commit the preedit. Cancel it before changing engines.
                        NativeInputOwnership.finishingEnglish(retainedEnglish) {
                            if (switching && (clientPreeditCached.isNotEmpty() || inputPanelCached.preedit.isNotEmpty())) {
                                sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                            }
                            if (current()) reset()
                        }
                    }
                    if (!current()) return@awaitFcitxJob
                    val enabled = enabledIme().map { it.uniqueName }
                    if (!current()) return@awaitFcitxJob
                    if (engine !in enabled) {
                        val available = availableIme()
                        if (!current()) return@awaitFcitxJob
                        check(available.any { it.uniqueName == engine }) { service.getString(R.string.i18n_m2_mode_engine_unavailable, engine) }
                        NativeInputOwnership.finishingEnglish(retainedEnglish) {
                            setEnabledIme((enabled + engine).toTypedArray())
                        }
                    }
                    if (!current()) return@awaitFcitxJob
                    if (profile != null) applyDoublePinyin(profile)
                    if (!current()) return@awaitFcitxJob
                    if (!engineReady) NativeInputOwnership.finishingEnglish(retainedEnglish) {
                        activateIme(engine)
                    }
                    if (current()) activeIme = currentIme()
                    if (!restoreNine && restore.isNotEmpty() && activeIme?.uniqueName == engine) {
                        for (key in restore) {
                            if (!current()) return@awaitFcitxJob
                            sendKey(key)
                        }
                    }
                    // Keep English-only width normalization aligned with the actual native IM.
                    if (current()) service.updateEnglishKeyboardActive(engine == "keyboard-us")
                }
                if (!current()) {
                    Log.d(
                        javaClass.simpleName,
                        "editor request stale surface=${request.surface} request=${request.requestId} " +
                            "reason=${editor.staleReason(request)}",
                    )
                    return@launch
                }
                // Publish the confirmed engine before clearing the pending layout guard.
                // Otherwise a queued render can pick up keyboard-us for one more frame.
                mode = target
                if (target == Mode.HANDWRITING) windows.attachWindow(HandwritingWindow())
                else {
                    val keyboard = windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow
                    keyboard.directMode = directMode
                    keyboard.phoneticMode = doubleMode
                    windows.attachWindow(keyboard)
                    // Activating the already-active pinyin engine may emit no IM update.
                    // Keep the editor-specific layout on restore and honor explicit layout choices.
                    if (restoreEditorLayout) keyboard.refreshLayoutForEditor()
                    else keyboard.switchLayout(TextKeyboard.Name, remember = false)
                }
                if (current() && restore.isNotEmpty()) {
                    if (restoreNine) activeNineKey()?.restoreDigits(restore)
                    drafts.save(owner, newId, "")
                }
                // Re-attaching an already active engine need not generate an IM
                // event. Publish its actual state instead of leaving the initial
                // "unavailable" label cached on the space key.
                activeIme?.let { if (current()) broadcaster.onImeUpdate(it) }
                if (engineRequest === request) renderer.pendingPinyin = false
                // M-70：只有引擎/窗口都成功返回后才写唯一模式契约；
                // 旧 `input-tools.mode` 由 store 的投影一并更新，不再有第二个写入者。
                if (current()) {
                    if (persistSelection) publishKeyboardSelection()
                    bar.refreshChineseLabel()
                }
                Log.d(
                    javaClass.simpleName,
                    "editor request applied surface=${request.surface} request=${request.requestId} " +
                        "session=${request.snapshot.editorSession} revision=${request.snapshot.compositionRevision} " +
                        "layout=${request.snapshot.layoutMode}",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current()) {
                    // M-70：模式切换失败时 renderer 也回滚，不能只把控制器 mode 改回去。
                    renderer.pendingPinyin = false
                    mode = previous
                    directMode = oldDirect
                    service.keyboardIntent.complete(nextMode)
                    service.expectKeyboard(requireNotNull(KeyboardMode.of(oldId)))
                    (windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow).directMode = oldDirect
                    doubleMode = oldPhonetic
                    (windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow).phoneticMode = doubleMode
                    nineKey = oldNineKey
                    AppPrefs.getInstance().internal.nineKeyKeyboard.setValue(previousLayoutFlag)
                    Log.d(
                        javaClass.simpleName,
                        "editor request failed surface=${request.surface} request=${request.requestId} " +
                            "rollback=${previous.name}:$previousLayoutFlag",
                    )
                    val keyboard = windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow
                    keyboard.switchLayout(TextKeyboard.Name, remember = false)
                    bar.refreshChineseLabel()
                    Toast.makeText(service, service.getString(R.string.i18n_m2_mode_switch_failed, e.message), Toast.LENGTH_LONG).show()
                }
            } finally {
                if (engineRequest === request) {
                    renderer.pendingPinyin = false
                    engineRequest = null
                }
            }
        }
    }

    fun voice() {
        // The bottom microphone and space swipe stay reachable during dictation.
        // A second request must not replace the recorder or discard its draft.
        if (windows.currentInputWindow is VoiceWindow) return
        val requestedAt = android.os.SystemClock.elapsedRealtime()
        if (!sessionActive || HandwritingWindow.isPassword(service.currentInputEditorInfo)) return
        val voiceLanguage=if(mode==Mode.ENGLISH) "en" else "cn"
        if(!InputToolPreferences.enabled(service,InputToolPreferences.voiceTool(voiceLanguage))) {
            Toast.makeText(service,service.getString(R.string.i18n_m2_mode_voice_disabled),Toast.LENGTH_LONG).show()
            return
        }
        val toolRevision=InputToolPreferences.revision(service,InputToolPreferences.voiceTool(voiceLanguage))
        val board = windows.currentInputWindow as? HandwritingWindow
        // M-70：语音窗口也绑定发起时的编辑器/组合/布局，切编辑器后旧请求不得再挂窗口。
        revision++
        val request = editor.begin(EditorSurface.VOICE)
        val connection = service.currentInputConnection
        fun current() = sessionActive && editor.isCurrent(request) &&
            connection != null && connection === service.currentInputConnection &&
            InputToolPreferences.enabled(service,InputToolPreferences.voiceTool(voiceLanguage)) &&
            toolRevision==InputToolPreferences.revision(service,InputToolPreferences.voiceTool(voiceLanguage))
        service.lifecycleScope.launch {
            try {
                // Bind to the originating board even if the engine becomes ready later.
                fcitx.runOnReady { if(!current())return@runOnReady }
                if (current()) {
                    if (service.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED &&
                        org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy.canPrewarm &&
                        !org.fcitx.fcitx5.android.input.voice.VoiceEngineReport.usesArmTranslation()) {
                        org.fcitx.fcitx5.android.input.voice.WarmVoiceModel.beginRequest(service)
                    }
                    if (board != null) windows.openInkVoice(board, voiceLanguage, requestedAt)
                    else windows.attachWindow(VoiceWindow(voiceLanguage, requestedAt))
                    Log.d(javaClass.simpleName, "editor request applied surface=${request.surface} request=${request.requestId}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current()) {
                    timber.log.Timber.w(e, "Voice panel open failed")
                    Toast.makeText(service, service.getString(R.string.i18n_m2_mode_voice_failed), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun calculator() {
        if (!sessionActive) return
        revision++
        val request = editor.begin(EditorSurface.CALCULATOR)
        val connection = service.currentInputConnection
        fun current() = sessionActive && editor.isCurrent(request) &&
            connection != null && connection === service.currentInputConnection
        service.lifecycleScope.launch {
            try {
                fcitx.runOnReady {
                    if (!current()) return@runOnReady
                    // v5.1 A2: the calculator must never commit (carry along) an unfinished
                    // Chinese preedit. Leave the composition untouched on entry so the user can
                    // still see/restore what they were typing after returning to the keyboard.
                    if (inputMethodEntryCached.languageCode.startsWith("zh") &&
                        (clientPreeditCached.isNotEmpty() || inputPanelCached.preedit.isNotEmpty())) {
                        // v5.1 A2: remember the unfinished composition so the calculator can
                        // restore it after committing its result (never carry it along, never
                        // silently drop it). M-70: 记录发起时的编辑器身份，返回时不再跨输入框重放。
                        calculatorPreedit = if (clientPreeditCached.isNotEmpty()) clientPreeditCached.toString()
                            else inputPanelCached.preedit.toString()
                        calculatorPreeditState = request.snapshot
                    } else service.finishComposing()
                    if (!current()) return@runOnReady
                    reset()
                }
                if (current()) {
                    windows.attachWindow(CalculatorWindow())
                    Log.d(javaClass.simpleName, "editor request applied surface=${request.surface} request=${request.requestId}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current()) Toast.makeText(service, service.getString(R.string.i18n_m2_mode_calculator_failed), Toast.LENGTH_LONG).show()
            }
        }
    }

    fun returnToMode() {
        if (sessionActive && service.languagePolicy.asciiOnly) windows.attachWindow(KeyboardWindow)
        else select(mode, false, direct = directMode, inkTool = mode == Mode.HANDWRITING)
    }

    private var calculatorPreedit: String = ""
    private var calculatorPreeditState: EditorSnapshot? = null

    /**
     * v5.1 A2: replay the Chinese preedit that was active when the calculator opened, so the
     * committed arithmetic result does not swallow the user's unfinished pinyin.
     * M-70：重放前必须仍是同一个编辑器/同一布局，切换到别的输入框后绝不把旧串带过去。
     */
    fun restoreCalculatorPreedit() {
        val text = calculatorPreedit
        val state = calculatorPreeditState
        calculatorPreedit = ""
        calculatorPreeditState = null
        if (text.isEmpty()) return
        if (state == null || !editor.stillSameEditor(state)) {
            Log.d(javaClass.simpleName, "calculator replay dropped: editor/layout changed")
            return
        }
        service.lifecycleScope.launch {
            delay(120)
            val now = android.os.SystemClock.uptimeMillis()
            org.fcitx.fcitx5.android.input.preedit.PreeditReplayer { code ->
                service.onKeyDown(code, android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0))
                service.onKeyUp(code, android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0))
            }.replay(text)
        }
    }

    private fun layoutPair() = BarBindings.pair(KeyCustomStore.preferences(context).getString(BarBindings.PAIR, null))

    internal fun currentChineseLayout(): SeeseaKeyboard {
        val active = currentKeyboard()
        if (active.id in BarBindings.chinese) return active
        return if (nineKey) SeeseaKeyboard.PINYIN_9 else
            SeeseaKeyboard.ofId(doubleMode?.id) ?: SeeseaKeyboard.PINYIN_26
    }

    fun toggleLayout() {
        if (!sessionActive || service.currentInputConnection == null ||
            HandwritingWindow.isPassword(service.currentInputEditorInfo)) return
        val pair = layoutPair()
        val target = BarBindings.next(pair, currentChineseLayout().id)
        if (target !in selectionStore.snapshot().enabledIds) {
            Toast.makeText(service, R.string.custom_pair_disabled, Toast.LENGTH_SHORT).show()
            return
        }
        applyKeyboard(requireNotNull(SeeseaKeyboard.ofId(target)))
    }

    fun chooseChinesePair() {
        if (!sessionActive) return
        val session = service.inputSessionId
        val ids = BarBindings.chinese
        val selected = layoutPair().toMutableList()
        val labels = ids.map { context.localizedResources().getString(requireNotNull(SeeseaKeyboard.ofId(it)).labelRes) }
        val builder = materialDialogBuilder(context)
        val palette = org.fcitx.fcitx5.android.ui.common.ImeDialogColors.current()
        val choices = palette.choiceColors()
        val panel = android.widget.LinearLayout(builder.context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        val ok = android.content.DialogInterface.BUTTON_POSITIVE
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        val rows = labels.mapIndexed { index, label ->
            android.widget.CheckBox(builder.context).apply {
                text = label
                setTextColor(choices)
                buttonTintList = choices
                isChecked = ids[index] in selected
                minHeight = (48 * resources.displayMetrics.density).toInt()
                panel.addView(this, -1, -2)
            }
        }
        fun render() {
            rows.forEach { row -> row.isEnabled = row.isChecked || selected.size < 2 }
            dialog.getButton(ok).isEnabled = BarBindings.validPair(selected)
        }
        rows.forEachIndexed { index, row ->
            row.setOnCheckedChangeListener { _, checked ->
                if (checked) selected.add(ids[index]) else selected.remove(ids[index])
                render()
            }
        }
        val list = android.widget.ScrollView(builder.context).apply {
            val margin = (16 * resources.displayMetrics.density).toInt()
            setPadding(margin, 0, margin, 0)
            addView(panel)
        }
        dialog = builder.setTitle(R.string.custom_pair_title)
            .setView(list)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (sessionActive && session == service.inputSessionId && BarBindings.validPair(selected)) {
                    val enabled = selectionStore.snapshot().enabledIds
                    if (!enabled.containsAll(selected)) selectionStore.setEnabled((enabled + selected).distinct())
                    BarBindings.write(context, BarBindings.PAIR, selected.joinToString(","))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        service.showDialog(dialog)
        if (dialog.isShowing) {
            if (!org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive)
                dialog.window?.setBackgroundDrawable(palette.background(context))
            dialog.findViewById<android.widget.TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(palette.ink)
            val actions = palette.choiceColors(palette.accent)
            for (id in listOf(ok, android.content.DialogInterface.BUTTON_NEGATIVE)) {
                dialog.getButton(id).setTextColor(actions)
            }
            render()
        }
    }

    /**
     * M-21 / P1：长按地球键弹出的「更改键盘」面板。
     *
     * 只列语言页真实启用的 Seesea 键盘（`enabled` + `order`），绝不列系统其它 IME；选中后立刻
     * 生效，并把当前项写回同一份 prefs（`current`），所以下一次进语言页显示的就是刚选的那一项。
     * 面板不增删键盘（不写 `order`）；齿轮只到 Seesea 的「语言与键盘」。
     */
    fun picker() {
        if (!sessionActive || service.languagePolicy.asciiOnly) return
        // M-70：面板请求绑定发起时的 session/revision/layout；面板本身是 IME 对话框，
        // 不能用 InputConnection 对象同一性否决用户点击（M-23 实测 gear 可点、卡片被误判）。
        val request = editor.begin(EditorSurface.PICKER)
        fun current() = sessionActive && editor.isCurrent(request) &&
            service.currentInputConnection != null
        if (!current()) return
        val code = currentCode()
        val epoch = service.keyDispatchEpoch
        val nine = nineKey
        KeyboardPickerDialog(context, service).show(
            checkedId = currentKeyboard().id,
            onSelect = { keyboard ->
                if (current() && keyboard.id in selectionStore.snapshot().enabledIds) {
                    applyKeyboard(keyboard)
                } else {
                    Log.d(
                        javaClass.simpleName,
                        "editor request stale surface=${request.surface} request=${request.requestId} " +
                            "reason=${editor.staleReason(request)}",
                    )
                }
            },
            onDismiss = {
                // Dismiss precedes onSelect. Only a cancellation in the same layout may
                // re-seat its original raw keys if the picker cleared the editor span.
                if (code.isNotEmpty()) service.lifecycleScope.launch {
                    delay(150)
                    if (!current() || epoch != service.keyDispatchEpoch || currentCode().isNotEmpty()) return@launch
                    if (nine) activeNineKey()?.restoreDigits(code)
                    else service.awaitFcitxJob {
                        if (clientPreeditCached.isNotEmpty() || inputPanelCached.preedit.isNotEmpty()) return@awaitFcitxJob
                        for (key in code) {
                            if (!current() || epoch != service.keyDispatchEpoch) return@awaitFcitxJob
                            sendKey(key)
                        }
                    }
                }
            },
        )
    }

    private fun currentKeyboard(): SeeseaKeyboard = when (mode) {
        Mode.HANDWRITING -> SeeseaKeyboard.HANDWRITING
        Mode.ENGLISH -> SeeseaKeyboard.ofId(directMode?.id) ?: SeeseaKeyboard.ENGLISH
        Mode.PINYIN -> if (nineKey) SeeseaKeyboard.PINYIN_9 else SeeseaKeyboard.ofId(doubleMode?.id) ?: SeeseaKeyboard.PINYIN_26
    }

    /**
     * M-70：模式状态的唯一写入口。`selectedId` 进 `language-page-keyboards`，
     * 旧 `input-tools.mode` 由 [KeyboardModeStore] 在同一调用里输出兼容投影。
     */
    private fun publishKeyboardSelection() {
        runCatching {
            val selected = requireNotNull(KeyboardMode.of(currentKeyboard().id))
            val id = selected.id
            service.keyboardIntent.complete(selected)
            if (!selectionStore.select(id)) {
                Log.w(javaClass.simpleName, "mode contract rejected current=$id (not enabled)")
            } else {
                // The synchronous 26/9 path has no engine activation callback.
                service.expectKeyboard(selected)
                Log.d(javaClass.simpleName, "mode contract selected=$id")
            }
        }
    }

    private fun applyKeyboard(keyboard: SeeseaKeyboard) {
        applyKeyboardNow(keyboard)
    }

    private fun changePhonetic(next: KeyboardMode): Boolean {
        if (!modeEnabled(next)) return false
        if (mode == Mode.PINYIN && currentKeyboard().id == next.id) {
            if (!windows.isMainKeyboard) windows.attachWindow(KeyboardWindow)
            return switchActiveKeyboardNow()
        }
        select(Mode.PINYIN, remember = false, persistSelection = true, phonetic = next)
        return true
    }

    private fun applyKeyboardNow(keyboard: SeeseaKeyboard) {
        when (keyboard) {
            SeeseaKeyboard.XIAOHE, SeeseaKeyboard.ZIRANMA, SeeseaKeyboard.MICROSOFT ->
                changePhonetic(requireNotNull(KeyboardMode.of(keyboard.id)))
            SeeseaKeyboard.PINYIN_26 -> chooseLayout(KeyboardLayoutChoice.KEY_26)
            SeeseaKeyboard.PINYIN_9 -> chooseLayout(KeyboardLayoutChoice.KEY_9)
            SeeseaKeyboard.HANDWRITING -> applyHandwriting()
            SeeseaKeyboard.WUBI, SeeseaKeyboard.STROKE, SeeseaKeyboard.JAPANESE, SeeseaKeyboard.KOREAN,
            SeeseaKeyboard.FRENCH, SeeseaKeyboard.GERMAN, SeeseaKeyboard.RUSSIAN, SeeseaKeyboard.ENGLISH ->
                select(Mode.ENGLISH, remember = false, persistSelection = true, direct = KeyboardMode.of(keyboard.id))
        }
    }

    internal fun requestHandwriting() {
        applyHandwriting()
    }

    private fun applyHandwriting(): Boolean {
        if (!InputToolPreferences.enabled(service, InputToolPreferences.Tool.HANDWRITING)) {
            Toast.makeText(
                service,
                service.getString(R.string.i18n_m2_mode_handwriting_disabled),
                Toast.LENGTH_LONG
            ).show()
            return false
        }
        val onKeyboard = InputToolPreferences.handwritingOnKeyboard(service)
        select(Mode.HANDWRITING, remember = false, persistSelection = true)
        // select() 在密码框/工具关闭时会把目标降级成拼音，那就不算切成功。
        return mode == Mode.HANDWRITING || (onKeyboard && mode == Mode.PINYIN &&
            !HandwritingWindow.isPassword(service.currentInputEditorInfo))
    }

}
