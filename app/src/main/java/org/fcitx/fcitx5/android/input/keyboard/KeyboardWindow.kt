/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.transition.Slide
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.CapabilityFlag
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.wm.EssentialWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.MainThreadBudget
import org.mechdancer.dependency.manager.must
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent

class KeyboardWindow : InputWindow.SimpleInputWindow<KeyboardWindow>(), EssentialWindow,
    InputBroadcastReceiver {

    private val service by manager.inputMethodService()
    private val fcitx by manager.fcitx()
    private val theme by manager.theme()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val windowManager: InputWindowManager by manager.must()
    private val popup: PopupComponent by manager.must()
    private val bar: KawaiiBarComponent by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()

    companion object : EssentialWindow.Key

    override val key: EssentialWindow.Key
        get() = KeyboardWindow

    override fun enterAnimation(lastWindow: InputWindow) = Slide().apply {
        slideEdge = Gravity.BOTTOM
    }.takeIf {
        // disable animation switching between picker
        lastWindow !is PickerWindow
    }

    override fun exitAnimation(nextWindow: InputWindow) =
        super.exitAnimation(nextWindow).takeIf {
            // disable animation switching between picker
            nextWindow !is PickerWindow
        }

    private lateinit var keyboardView: FrameLayout
    internal val handwritingOverlayHost: FrameLayout get() = keyboardView
    internal var dismissHandwritingOverlay: (() -> Unit)? = null

    internal var directMode: KeyboardMode? = null
    internal var phoneticMode: KeyboardMode? = null
    internal var pendingPinyin = false

    private fun traceEnabled() = BuildConfig.DEBUG && FixtureTimingTrace.isEnabled() &&
        service.currentInputEditorInfo?.packageName == "org.fcitx.v058fixture"

    private val layouts = KeyboardLayouts({ context }, { theme }, ::traceEnabled)
    private var attached: KeyboardLayouts.Layout<BaseKeyboard>? = null
    val currentLayoutName: String get() = attached?.name.orEmpty()

    private var sensitiveEditor = true
    private var currentIme: InputMethodEntry? = null
    private fun preferredTextLayout(): String =
        if (!service.languagePolicy.asciiOnly && AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()) {
            NineKeySentenceKeyboard.Name
        } else {
            TextKeyboard.Name
        }
    private var lastSymbolType: String by AppPrefs.getInstance().internal.lastSymbolLayout

    private fun textMode() = service.languagePolicy.let { policy ->
        KeyboardLayouts.textMode(
            policy.asciiOnly, pendingPinyin, currentIme?.uniqueName, directMode, phoneticMode, policy.englishEnabled,
        )
    }

    /** The keyboard that is currently attached, for windows that need to route actions back. */
    val activeKeyboard: BaseKeyboard? get() = attached?.view?.value

    internal fun refreshLetterBindings(changed: Set<KeyRef>) = layouts.refreshLetterBindings(changed)

    private var localBar: LocalCodeBar? = null
    internal val hasLocalInput get() = localBar?.pending == true

    internal val pendingEditText: String?
        get() = localBar?.pendingEditText ?: (activeKeyboard as? NineKeySentenceKeyboard)?.pendingEditText

    internal fun resetAfterEditorCommand() {
        localBar?.handle(KeyAction.ClearPreeditAction)
        layouts.resetAfterEditorCommand()
    }

    private fun clearLocalBar() {
        localBar?.dispose()
        localBar = null
    }

    private fun resetLocalBar() {
        clearLocalBar()
        val keyboard = activeKeyboard as? TextKeyboard ?: return
        if (sensitiveEditor || service.languagePolicy.asciiOnly || keyboard.parent !== keyboardView) return
        val language = attached?.language ?: return
        val session = service.inputSessionId
        localBar = LocalCodeBar(bar, language, theme, { prefix ->
            service.currentInputConnection?.getTextBeforeCursor(prefix.length, 0)?.toString() == prefix
        }, {
            session == service.inputSessionId && activeKeyboard === keyboard && !sensitiveEditor
        }) { word ->
            commonKeyActionListener.listener.onKeyAction(KeyAction.CommitAction(word), KeyActionListener.Source.Keyboard)
        }.also { it.attach() }
    }

    private val keyActionListener = KeyActionListener { it, source ->
        if (localBar?.handle(it, literal = source == KeyActionListener.Source.Popup) == true)
            return@KeyActionListener
        if (it is KeyAction.LayoutSwitchAction) {
            switchLayout(it.act)
        } else {
            commonKeyActionListener.listener.onKeyAction(it, source)
        }
    }

    private val popupActionListener: PopupActionListener by lazy {
        popup.listener
    }

    // This will be called EXACTLY ONCE
    override fun onCreateView(): View {
        keyboardView = context.frameLayout(R.id.keyboard_view)
        attachLayout(layoutForEditor(service.currentInputEditorInfo))
        // G26: 视口（分屏/横屏/浮窗）变化不会重建服务，只能在布局回调里重新取档位。
        keyboardView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layouts.refreshDensity() }
        keyboardView.post { layouts.refreshDensity() }
        return keyboardView
    }

    private fun layoutForEditor(info: EditorInfo?): String {
        // Never apply a cached nine-key layout to an ASCII-only editor.
        if (service.languagePolicy.asciiOnly || (info != null && PasswordFieldPolicy.isPassword(info))) return TextKeyboard.Name
        return when ((info?.inputType ?: InputType.TYPE_NULL) and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE -> NumberKeyboard.Name
            else -> preferredTextLayout()
        }
    }

    private fun touchOwner(): Long? {
        val info = service.currentInputEditorInfo
        val mode = textMode()
        if (mode == KeyboardMode.English || mode.direct || service.isEnglishKeyboardActive() ||
            !PasswordFieldPolicy.allowsLearning(info) ||
            !org.fcitx.fcitx5.android.input.candidates.EnglishHabit.permitted(true, true, info?.inputType) ||
            // A live pinyin composition is exactly when the next tap belongs
            // to the trace. Editor policy above decides learning eligibility.
            service.currentInputConnection == null ||
            !org.fcitx.fcitx5.android.data.correction.CorrectionPolicy.read(context).near) return null
        return service.inputSessionId
    }

    private fun bindKeyboard(keyboard: BaseKeyboard) {
        keyboard.touchSession = if (keyboard is TextKeyboard || keyboard is NineKeySentenceKeyboard) ::touchOwner else null
        keyboard.keyActionListener = keyActionListener
        keyboard.popupActionListener = popupActionListener
    }

    private fun detachKeyboard(removeView: Boolean) {
        activeKeyboard?.let {
            it.onDetach()
            if (removeView) keyboardView.removeView(it)
            it.touchSession = null
            it.keyActionListener = null
            it.popupActionListener = null
        }
    }

    private fun attachLayout(target: String) {
        val layout = layouts.find(target, textMode()) ?: return
        val next = layout.view.value
        attached = layout
        next.applyDensity(layouts.resolveDensity())
        bindKeyboard(next)
        keyboardView.apply { add(next, lParams(matchParent, matchParent)) }
        resetLocalBar()
        if (next is NineKeySentenceKeyboard) {
            next.sideColumn.bindIdleControls(bar.controls)
            next.onToggleExpand = { bar.toggleExpandedCandidates() }
        }
        next.onAttach()
        next.onReturnDrawableUpdate(returnKeyDrawable.resourceId)
        // The input thread may still be activating pinyin. Never block this frame
        // on a native snapshot or copy the outgoing English label to the new keys.
        val entry = currentIme
        if (pendingPinyin && !service.languagePolicy.asciiOnly && next is TextKeyboard &&
            (entry == null || entry.uniqueName == "keyboard-us")) {
            next.showPendingPinyin()
        } else if (entry != null) {
            next.onInputMethodUpdate(entry)
        }
        onActiveKeyboardChanged?.invoke()
        if (traceEnabled()) FixtureTimingTrace.log("G61Probe", "keyboardAttached=$target")
    }

    /** 用户反馈 ②：键盘切换后 InputView 需要重算 preedit 条（九键折叠 / 26 键恢复）。 */
    var onActiveKeyboardChanged: (() -> Unit)? = null

    private var layoutRevision = 0L

    fun switchLayout(to: String, remember: Boolean = true) {
        val owner = service.inputSessionId
        val request = ++layoutRevision
        val requested = to.ifEmpty { lastSymbolType }
        val target = if (requested == TextKeyboard.Name) preferredTextLayout() else requested
        val render = Runnable {
            // An earlier posted render must not undo a newer synchronous switch.
            if (request != layoutRevision || owner != service.inputSessionId) return@Runnable
            val next = layouts.find(target, textMode())
            if (next == null) {
                if (remember) lastSymbolType = PickerWindow.Key.Symbol.name
                windowManager.attachWindow(PickerWindow.Key.Symbol)
                return@Runnable
            }
            if (next === attached) return@Runnable
            dismissHandwritingOverlay?.invoke()
            clearLocalBar()
            detachKeyboard(removeView = true)
            // Resolve again after teardown callbacks, before creating the incoming view.
            attachLayout(target)
            if (windowManager.isAttached(this)) notifyBarLayoutChanged()
        }
        // A globe tap already runs on the main thread. Draw the selected keyboard before
        // an engine callback can race this request. Keep unrelated window changes posted.
        if (pendingPinyin && to == TextKeyboard.Name && Looper.myLooper() == Looper.getMainLooper()) {
            render.run()
        } else {
            ContextCompat.getMainExecutor(service).execute(render)
        }
    }

    internal fun refreshLayoutForEditor() {
        switchLayout(layoutForEditor(service.currentInputEditorInfo), remember = false)
    }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        dismissHandwritingOverlay?.invoke()
        // S6: the first frame after an editor switch is the one users feel as keyboard lag.
        val budgetStart = System.nanoTime()
        activeKeyboard?.onInputSessionStarted()
        sensitiveEditor = capFlags.has(CapabilityFlag.PasswordOrSensitive)
        val policy = service.languagePolicy
        directMode = policy.selected.takeIf { !policy.asciiOnly && it.direct }
        phoneticMode = policy.selected.takeIf { !policy.asciiOnly && it.profile != null }
        pendingPinyin = policy.engine != "keyboard-us"
        if (::keyboardView.isInitialized) resetLocalBar()
        currentIme = fcitx.runImmediately { inputMethodEntryCached }.takeIf { it.uniqueName == policy.engine }
        if (currentIme == null && pendingPinyin) (activeKeyboard as? TextKeyboard)?.showPendingPinyin()
        switchLayout(layoutForEditor(info), remember = false)
        MainThreadBudget.record("keyboard.onStartInput", System.nanoTime() - budgetStart)
    }

    override fun onStatusAreaUpdate(actions: Array<org.fcitx.fcitx5.android.core.Action>) {
        localBar?.refreshScript()
    }

    override fun onImeUpdate(ime: InputMethodEntry) {
        if (ime.uniqueName == "keyboard-us" && (pendingPinyin || !service.languagePolicy.acceptsUsEngine)) return
        currentIme = ime
        if (currentLayoutName == TextKeyboard.Name) {
            refreshLayoutForEditor()
        }
        activeKeyboard?.onInputMethodUpdate(ime)
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        activeKeyboard?.onPreeditUpdate(data.preedit.toString())
        if (!data.preedit.isEmpty()) bar.onCompositionEdited()
    }

    override fun onClientPreeditUpdate(data: FormattedText) {
        activeKeyboard?.onPreeditUpdate(data.toString())
        if (!data.isEmpty()) bar.onCompositionEdited()
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) {
        activeKeyboard?.onPunctuationUpdate(mapping)
    }

    override fun onReturnKeyDrawableUpdate(resourceId: Int) {
        activeKeyboard?.onReturnDrawableUpdate(resourceId)
    }

    override fun onAttached() {
        if (::keyboardView.isInitialized && localBar == null) resetLocalBar()
        activeKeyboard?.let {
            bindKeyboard(it)
            it.onAttach()
        }
        notifyBarLayoutChanged()
    }

    override fun onDetached() {
        clearLocalBar()
        dismissHandwritingOverlay?.invoke()
        detachKeyboard(removeView = false)
        popup.dismissAll()
    }

    // Call this when
    // 1) the keyboard window was newly attached
    // 2) currently keyboard window is attached and switchLayout was used
    private fun notifyBarLayoutChanged() {
        val textLayout = when (currentLayoutName) {
            NineKeySentenceKeyboard.Name, TextKeyboard.Name -> currentLayoutName
            else -> preferredTextLayout()
        }
        bar.onKeyboardLayoutSwitched(currentLayoutName == NumberKeyboard.Name, textLayout == NineKeySentenceKeyboard.Name)
    }
}
