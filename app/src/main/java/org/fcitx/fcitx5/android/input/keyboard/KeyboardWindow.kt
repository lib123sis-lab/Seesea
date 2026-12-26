/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode

import org.fcitx.fcitx5.android.data.keycustom.KeyLayout
import org.fcitx.fcitx5.android.data.keycustom.KeyRef

import android.content.res.Configuration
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
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.utils.MainThreadBudget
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
import org.mechdancer.dependency.manager.must
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import timber.log.Timber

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

    private fun textLayout(scope: KeyLayout, language: KeyboardMode? = null) = keyboardLayout(TextKeyboard.Name) {
        TextKeyboard(context, theme, scope, language)
    }

    internal var directMode: KeyboardMode? = null
    private val directLayouts = KeyboardMode.entries.filter { it.direct }.associateWith { textLayout(requireNotNull(KeyLayout.forMode(it.id)), it) }
    internal var phoneticMode: KeyboardMode? = null
    private val phoneticLayouts = KeyboardMode.entries.filter { it.profile != null }
        .associateWith { textLayout(requireNotNull(KeyLayout.forMode(it.id))) }
    private val englishText = textLayout(KeyLayout.ENGLISH)
    private val requestedLayout get() = if (sensitiveEditor) englishText else directLayouts[directMode] ?: englishText
    private var attachedLayout = englishText
    // The two text layouts have the same name. During activation the old engine can
    // still report keyboard-us, so choose the requested layout before its callback.
    internal var pendingPinyin = false
    private fun wantsEnglish() = sensitiveEditor || (!pendingPinyin && currentIme?.uniqueName == "keyboard-us")
    private var attachedEnglish = false
    private val keyboards = mapOf(
        TextKeyboard.Name to textLayout(KeyLayout.PINYIN),
        NineKeySentenceKeyboard.Name to keyboardLayout(NineKeySentenceKeyboard.Name) { NineKeySentenceKeyboard(context, theme) },
        NumberKeyboard.Name to keyboardLayout(NumberKeyboard.Name) { NumberKeyboard(context, theme) },
    )

    private fun keyboardLayout(name: String, create: () -> BaseKeyboard): Lazy<BaseKeyboard> =
        lazy(LazyThreadSafetyMode.NONE) {
            val trace = BuildConfig.DEBUG && FixtureTimingTrace.isEnabled() &&
                service.currentInputEditorInfo?.packageName == "org.fcitx.v058fixture"
            val start = if (trace) System.nanoTime() else 0L
            create().also {
                if (trace) {
                    FixtureTimingTrace.log("G61Probe", "keyboardCreated=$name constructionUs=${(System.nanoTime() - start) / 1_000}")
                }
            }
        }
    private var currentKeyboardName = ""
    val currentLayoutName: String get() = currentKeyboardName
    private var sensitiveEditor = true
    private var currentIme: InputMethodEntry? = null
    private fun preferredTextLayout(): String =
        if (AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()) {
            NineKeySentenceKeyboard.Name
        } else {
            TextKeyboard.Name
        }
    private var lastSymbolType: String by AppPrefs.getInstance().internal.lastSymbolLayout

    private val currentKeyboard: BaseKeyboard? get() = if (currentKeyboardName == TextKeyboard.Name) attachedLayout.value else keyboards[currentKeyboardName]?.value

    /** The keyboard that is currently attached, for windows that need to route actions back. */
    val activeKeyboard: BaseKeyboard? get() = currentKeyboard

    /** Detached layouts are cached too. Never instantiate a layout just to edit its keys. */
    internal fun refreshLetterBindings(changed: Set<KeyRef>): Boolean {
        if (changed.isEmpty()) return true
        val layouts = sequenceOf(keyboards.getValue(TextKeyboard.Name), englishText) +
            directLayouts.values + phoneticLayouts.values
        return layouts.all { !it.isInitialized() || it.value.refreshLetterBindings(changed) }
    }

    private var localBar: LocalCodeBar? = null
    internal val hasLocalInput get() = localBar?.pending == true

    internal val pendingEditText: String?
        get() = localBar?.pendingEditText ?: (currentKeyboard as? NineKeySentenceKeyboard)?.pendingEditText

    internal fun resetAfterEditorCommand() {
        localBar?.handle(KeyAction.ClearPreeditAction)
        // The digits may be retained under a picker or the number layout.
        val nineKey = keyboards.getValue(NineKeySentenceKeyboard.Name)
        if (nineKey.isInitialized()) (nineKey.value as NineKeySentenceKeyboard).resetAfterEditorCommand()
    }

    private fun resetLocalBar() {
        localBar?.dispose()
        localBar = null
        val keyboard = currentKeyboard as? TextKeyboard ?: return
        if (!attachedEnglish || sensitiveEditor || keyboard.parent !== keyboardView) return
        val language = directLayouts.entries.find { it.value === attachedLayout }?.key ?: return
        val session = service.inputSessionId
        localBar = LocalCodeBar(bar, language, theme, { prefix ->
            service.currentInputConnection?.getTextBeforeCursor(prefix.length, 0)?.toString() == prefix
        }, {
            session == service.inputSessionId && currentKeyboard === keyboard && !sensitiveEditor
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
        keyboardView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refreshDensity() }
        keyboardView.post { refreshDensity() }
        return keyboardView
    }

    /**
     * 当前视口对应的密度档。
     *
     * 取的是 IME 视口配置（`Configuration.screenWidthDp/screenHeightDp`）：分屏、浮窗与横屏时
     * 系统会把它更新成键盘真正拿到的窗口尺寸，`InputView.resolveKeyboardSize()` 也是拿同一组
     * 字段做「宿主窗口更小」的判断，这里沿用同一信号，避免出现两套互相打架的阈值。
     */
    private fun resolveDensity(): Density {
        val config = context.resources.configuration
        val metrics = context.resources.displayMetrics
        val pxDensity = if (metrics.density > 0f) metrics.density else 1f
        val widthDp = if (config.screenWidthDp > 0) config.screenWidthDp.toFloat()
        else metrics.widthPixels / pxDensity
        val heightDp = if (config.screenHeightDp > 0) config.screenHeightDp.toFloat()
        else metrics.heightPixels / pxDensity
        return KeyboardDensityPolicy.density(
            heightDp,
            widthDp,
            config.orientation == Configuration.ORIENTATION_LANDSCAPE,
        )
    }

    /** Refresh only the layouts that have already been created. */
    private fun refreshDensity() {
        val target = resolveDensity()
        var changed = false
        for (layout in keyboards.values) {
            if (!layout.isInitialized()) continue
            val keyboard = layout.value
            if (keyboard.appliedDensity == target) continue
            keyboard.applyDensity(target)
            changed = true
        }
        if (changed) Timber.tag("G26").d("keyboard density -> %s", target)
    }

    private fun layoutForEditor(info: EditorInfo?): String {
        // The mode controller keeps password editors on the English text keyboard.
        if (info != null && PasswordFieldPolicy.isPassword(info)) return TextKeyboard.Name
        return when ((info?.inputType ?: InputType.TYPE_NULL) and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE -> NumberKeyboard.Name
            else -> preferredTextLayout()
        }
    }

    private fun touchOwner(): Long? {
        val info = service.currentInputEditorInfo
        if (sensitiveEditor || wantsEnglish() || service.isEnglishKeyboardActive() ||
            !PasswordFieldPolicy.allowsLearning(info) ||
            !org.fcitx.fcitx5.android.input.candidates.EnglishHabit.permitted(true, true, info?.inputType) ||
            // A live pinyin composition is exactly when the next tap belongs
            // to the trace. Editor policy above decides learning eligibility.
            service.currentInputConnection == null ||
            !org.fcitx.fcitx5.android.data.correction.CorrectionPolicy.read(context).near) return null
        return service.inputSessionId
    }

    private fun detachCurrentLayout() {
        localBar?.dispose()
        localBar = null
        currentKeyboard?.also {
            it.onDetach()
            keyboardView.removeView(it)
            it.touchSession = null
            it.keyActionListener = null
            it.popupActionListener = null
        }
    }

    private fun attachLayout(target: String) {
        val english = target == TextKeyboard.Name && wantsEnglish()
        if (target == TextKeyboard.Name) attachedLayout = if (english) requestedLayout
            else phoneticLayouts[phoneticMode] ?: keyboards.getValue(target)
        val nextKeyboard = if (target == TextKeyboard.Name) attachedLayout.value else keyboards[target]?.value ?: return
        attachedEnglish = english
        currentKeyboardName = target
        nextKeyboard.let {
            it.applyDensity(resolveDensity())
            it.touchSession = if (it is TextKeyboard || it is NineKeySentenceKeyboard) ::touchOwner else null
            it.keyActionListener = keyActionListener
            it.popupActionListener = popupActionListener
            keyboardView.apply { add(it, lParams(matchParent, matchParent)) }
            resetLocalBar()
            if (it is NineKeySentenceKeyboard) {
                it.sideColumn.bindIdleControls(bar.controls)
                it.onToggleExpand = { bar.toggleExpandedCandidates() }
            }
            it.onAttach()
            it.onReturnDrawableUpdate(returnKeyDrawable.resourceId)
            // The input thread may still be activating pinyin. Never block this frame
            // on a native snapshot or copy the outgoing English label to the new keys.
            val entry = currentIme
            if (pendingPinyin && !sensitiveEditor && it is TextKeyboard &&
                (entry == null || entry.uniqueName == "keyboard-us")) {
                it.showPendingPinyin()
            } else if (entry != null) {
                it.onInputMethodUpdate(entry)
            }
            onActiveKeyboardChanged?.invoke()
            if (BuildConfig.DEBUG && FixtureTimingTrace.isEnabled() &&
                service.currentInputEditorInfo?.packageName == "org.fcitx.v058fixture"
            ) FixtureTimingTrace.log("G61Probe", "keyboardAttached=$target")
        }
    }

    /** 用户反馈 ②：键盘切换后 InputView 需要重算 preedit 条（九键折叠 / 26 键恢复）。 */
    var onActiveKeyboardChanged: (() -> Unit)? = null

    fun switchLayout(to: String, remember: Boolean = true) {
        val requested = to.ifEmpty { lastSymbolType }
        val target = if (requested == TextKeyboard.Name) preferredTextLayout() else requested
        val render = Runnable {
            if (keyboards.containsKey(target)) {
                if (remember && target != TextKeyboard.Name &&
                    target != NineKeySentenceKeyboard.Name && target != NumberKeyboard.Name
                ) {
                    lastSymbolType = target
                }
                if (target == currentKeyboardName && (target != TextKeyboard.Name || wantsEnglish() == attachedEnglish &&
                    attachedLayout === (if (attachedEnglish) requestedLayout else phoneticLayouts[phoneticMode] ?: keyboards[target]))) return@Runnable
                dismissHandwritingOverlay?.invoke()
                detachCurrentLayout()
                attachLayout(target)
                if (windowManager.isAttached(this)) {
                    notifyBarLayoutChanged()
                }
            } else {
                if (remember) {
                    lastSymbolType = PickerWindow.Key.Symbol.name
                }
                windowManager.attachWindow(PickerWindow.Key.Symbol)
            }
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
        currentKeyboard?.onInputSessionStarted()
        sensitiveEditor = capFlags.has(CapabilityFlag.PasswordOrSensitive)
        if (::keyboardView.isInitialized) resetLocalBar()
        currentIme = fcitx.runImmediately { inputMethodEntryCached }
        switchLayout(layoutForEditor(info), remember = false)
        MainThreadBudget.record("keyboard.onStartInput", System.nanoTime() - budgetStart)
    }

    override fun onImeUpdate(ime: InputMethodEntry) {
        if (pendingPinyin && !sensitiveEditor && ime.uniqueName == "keyboard-us") return
        currentIme = ime
        if (currentKeyboardName == TextKeyboard.Name) {
            refreshLayoutForEditor()
        }
        currentKeyboard?.onInputMethodUpdate(ime)
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        currentKeyboard?.onPreeditUpdate(data.preedit.toString())
        if (!data.preedit.isEmpty()) bar.onCompositionEdited()
    }

    override fun onClientPreeditUpdate(data: FormattedText) {
        currentKeyboard?.onPreeditUpdate(data.toString())
        if (!data.isEmpty()) bar.onCompositionEdited()
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) {
        currentKeyboard?.onPunctuationUpdate(mapping)
    }

    override fun onReturnKeyDrawableUpdate(resourceId: Int) {
        currentKeyboard?.onReturnDrawableUpdate(resourceId)
    }

    override fun onAttached() {
        if (::keyboardView.isInitialized && localBar == null) resetLocalBar()
        currentKeyboard?.let {
            it.touchSession = if (it is TextKeyboard || it is NineKeySentenceKeyboard) ::touchOwner else null
            it.keyActionListener = keyActionListener
            it.popupActionListener = popupActionListener
            it.onAttach()
        }
        notifyBarLayoutChanged()
    }

    override fun onDetached() {
        localBar?.dispose()
        localBar = null
        dismissHandwritingOverlay?.invoke()
        currentKeyboard?.let {
            it.onDetach()
            it.touchSession = null
            it.keyActionListener = null
            it.popupActionListener = null
        }
        popup.dismissAll()
    }

    // Call this when
    // 1) the keyboard window was newly attached
    // 2) currently keyboard window is attached and switchLayout was used
    private fun notifyBarLayoutChanged() {
        val textLayout = when (currentKeyboardName) {
            NineKeySentenceKeyboard.Name, TextKeyboard.Name -> currentKeyboardName
            else -> preferredTextLayout()
        }
        bar.onKeyboardLayoutSwitched(currentKeyboardName == NumberKeyboard.Name, textLayout == NineKeySentenceKeyboard.Name)
    }
}

/**
 * Where the preedit / candidate strip is drawn, relative to the keyboard surface.
 *
 * The strip used to sit at a fixed `keyboardTop - stripHeight`, i.e. *outside* the keyboard and
 * therefore outside the region the host is told is covered by the IME (`onComputeInsets`). In a
 * browser omnibox (Chrome full screen search) that paints the composing string on top of the page
 * content instead of inside the input method window. Keeping this decision pure makes it testable
 * on the JVM without inflating any view.
 */
internal enum class StripPlacement { ABOVE_KEYBOARD, INSIDE_KEYBOARD }

/**
 * Host signals that decide [StripPlacement]. Filled from the current `EditorInfo` plus the
 * service's fullscreen judgement; all flags are plain booleans so unit tests stay Android-free.
 */
internal data class StripHostSignals(
    val fullscreenExtract: Boolean = false,
    val noExtractUi: Boolean = false,
    val browserTextField: Boolean = false,
    val uriVariation: Boolean = false,
)

/**
 * Resolved strip placement plus whether the host can be trusted to report a usable cursor
 * rectangle. Extract/omnibox hosts report cursor bounds in page coordinates that cannot be mapped
 * onto the IME window, so the composing string must not be glued to text that already reached the
 * field.
 */
internal data class StripPlacementResult(
    val placement: StripPlacement,
    val hostCursorRectTrusted: Boolean,
) {
    val insideKeyboard: Boolean
        get() = placement == StripPlacement.INSIDE_KEYBOARD

    /** Top edge of the strip for a keyboard whose top edge is [keyboardTop]. */
    fun topY(keyboardTop: Int, stripHeight: Int): Int = when (placement) {
        StripPlacement.ABOVE_KEYBOARD -> keyboardTop - stripHeight
        StripPlacement.INSIDE_KEYBOARD -> keyboardTop
    }
}

/**
 * Layout of the local preedit row inside the strip band.
 *
 * With [StripPlacement.INSIDE_KEYBOARD] the strip is drawn over the keyboard surface, where the only
 * room available is the candidate bar itself. The preedit row is therefore laid out *within* that
 * band: [maxPreeditHeight] caps it to the bar and [preeditOffsetY] moves it down by exactly one band
 * height, so it shares the candidates' row. It must never grow [stripHeight] nor reach past
 * [preeditBottom], which is what used to push the pinyin preview below the bar and onto the toolbar.
 */
internal data class StripPreeditLayout(
    /** Height of the candidate bar band; the preedit row never grows it. */
    val stripHeight: Int,
    /** Downward translation of the preedit row; equal to [stripHeight] inside the keyboard. */
    val preeditOffsetY: Int,
    /** Whether the local preedit row is painted at all. */
    val drawLocalPreedit: Boolean,
    /** Cap for the measured preedit height, `0` meaning "wrap content". */
    val maxPreeditHeight: Int,
) {
    /** Bottom edge of the preedit row, relative to the top of the strip band. */
    val preeditBottom: Int
        get() = preeditOffsetY

    /** Height the row is actually measured at after [maxPreeditHeight] is applied. */
    fun appliedPreeditHeight(preeditHeight: Int): Int =
        if (maxPreeditHeight > 0) preeditHeight.coerceIn(0, maxPreeditHeight)
        else preeditHeight.coerceAtLeast(0)

    /** Top edge of the preedit row, relative to the top of the strip band. */
    fun preeditTop(preeditHeight: Int): Int = preeditOffsetY - appliedPreeditHeight(preeditHeight)
}

internal object CandidateBarPlacement {

    // Copies of the InputType / EditorInfo constants, kept as literals so this object does not
    // touch android.jar from JVM unit tests. Values are stable public API.
    private const val MASK_CLASS = 0x0000000f
    private const val MASK_VARIATION = 0x00000ff0
    private const val CLASS_TEXT = 0x00000001
    private const val VARIATION_URI = 0x00000010
    private const val VARIATION_WEB_EDIT_TEXT = 0x0000000a
    private const val IME_FLAG_NO_EXTRACT_UI = 0x10000000

    /**
     * Browsers that place their address bar at the top of the screen and keep the page behind the
     * IME. They are the hosts where a strip above the keyboard visibly covers page content.
     */
    private val BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.chromium.chrome",
        "com.microsoft.emmx",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "com.brave.browser",
        "com.sec.android.app.sbrowser",
        "com.duckduckgo.mobile.android",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.UCMobile.intl",
        "com.tencent.mtt",
        "com.baidu.searchbox",
        "com.quark.browser",
    )

    fun signalsFrom(editorInfo: EditorInfo?, fullscreenExtract: Boolean): StripHostSignals {
        if (editorInfo == null) return StripHostSignals(fullscreenExtract = fullscreenExtract)
        val cls = editorInfo.inputType and MASK_CLASS
        val variation = editorInfo.inputType and MASK_VARIATION
        val textField = cls == CLASS_TEXT
        return StripHostSignals(
            fullscreenExtract = fullscreenExtract,
            noExtractUi = editorInfo.imeOptions and IME_FLAG_NO_EXTRACT_UI != 0,
            browserTextField = textField && editorInfo.packageName in BROWSER_PACKAGES,
            uriVariation = textField &&
                (variation == VARIATION_URI || variation == VARIATION_WEB_EDIT_TEXT),
        )
    }

    fun resolve(signals: StripHostSignals): StripPlacementResult {
        // IME_FLAG_NO_EXTRACT_UI only says "never take over the screen"; it is NOT a promise that
        // the host paints the composing string. Treating it as "inside" hid the local preedit row
        // on ordinary search fields (vivo 设置搜索 sets 0x10000000) — the pinyin string vanished
        // while candidates still worked (2026-12-04 device repro). Only a real extract UI or a
        // browser omnibox puts the strip inside the keyboard.
        val inside = signals.fullscreenExtract ||
            (signals.browserTextField && signals.uriVariation)
        return StripPlacementResult(
            placement = if (inside) StripPlacement.INSIDE_KEYBOARD else StripPlacement.ABOVE_KEYBOARD,
            hostCursorRectTrusted = !inside,
        )
    }

    /**
     * Whether the host paints the composing string itself: a fullscreen extract UI, or a browser
     * omnibox. Showing the local preedit row there duplicates the same characters, so
     * [#preeditLayout] keeps it hidden. A plain NO_EXTRACT_UI field does not qualify.
     */
    fun hostShowsComposing(signals: StripHostSignals): Boolean =
        signals.fullscreenExtract || (signals.browserTextField && signals.uriVariation)

    /**
     * Resolve how the local preedit row takes part in the strip. Ordinary hosts keep the row above
     * the keyboard, untouched. Inside the keyboard the row is folded into the candidate bar: it is
     * capped to [stripHeight] and translated down by the same amount, so the bar never grows and the
     * row's bottom edge stays on the band's bottom edge.
     *
     * [floating] marks the tablet floating (small window) surface. That surface is a compact,
     * movable panel: its candidate bar row is the only place the strip has, and folding the pinyin
     * row into it (or hiding it because the host asked for no extract UI) makes the small window
     * look like it accepts no pinyin at all (v0.5.8 平板小窗 feedback: 小窗里打字没有拼音预览).
     * A floating panel therefore always paints the local row above its keyboard, where it cannot
     * collide with the candidate row either.
     */
    fun preeditLayout(
        signals: StripHostSignals,
        stripHeight: Int,
        floating: Boolean = false,
    ): StripPreeditLayout {
        val band = stripHeight.coerceAtLeast(0)
        if (floating) {
            return StripPreeditLayout(
                stripHeight = band,
                preeditOffsetY = 0,
                drawLocalPreedit = true,
                maxPreeditHeight = 0,
            )
        }
        if (!resolve(signals).insideKeyboard) {
            return StripPreeditLayout(
                stripHeight = band,
                preeditOffsetY = 0,
                drawLocalPreedit = true,
                maxPreeditHeight = 0,
            )
        }
        if (hostShowsComposing(signals) || band == 0) {
            return StripPreeditLayout(
                stripHeight = band,
                preeditOffsetY = 0,
                drawLocalPreedit = false,
                maxPreeditHeight = 0,
            )
        }
        return StripPreeditLayout(
            stripHeight = band,
            preeditOffsetY = band,
            drawLocalPreedit = true,
            maxPreeditHeight = band,
        )
    }
}

/**
 * What the strip shows: normally the auxiliary hint plus the composing preedit, but only the
 * remaining composing string when the host cursor rectangle cannot be trusted (see
 * [StripPlacementResult.hostCursorRectTrusted]). Committed characters already live in the field;
 * repeating them above it is the `候选shu chu` residue the user reported.
 */
internal object StripPreeditText {
    fun showsAuxiliaryText(hostCursorRectTrusted: Boolean): Boolean = hostCursorRectTrusted

    fun compose(auxUp: String, preedit: String, hostCursorRectTrusted: Boolean): String =
        if (showsAuxiliaryText(hostCursorRectTrusted)) auxUp + preedit else preedit
}
