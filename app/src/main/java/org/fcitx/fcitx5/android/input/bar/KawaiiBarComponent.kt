/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar

import org.fcitx.fcitx5.android.data.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.input.toolbar.ToolbarActions
import org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout
import org.fcitx.fcitx5.android.data.theme.*
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.CapabilityFlag
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent.CandidateListEvent
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.State.ClickToAttachWindow
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.State.ClickToDetachWindow
import org.fcitx.fcitx5.android.input.bar.ExpandButtonStateMachine.State.Hidden
import org.fcitx.fcitx5.android.input.bar.KawaiiBarStateMachine.BooleanKey.CandidateEmpty
import org.fcitx.fcitx5.android.input.bar.KawaiiBarStateMachine.BooleanKey.PreeditEmpty
import org.fcitx.fcitx5.android.input.bar.KawaiiBarStateMachine.TransitionEvent.CandidatesUpdated
import org.fcitx.fcitx5.android.input.bar.KawaiiBarStateMachine.TransitionEvent.ExtendedWindowAttached
import org.fcitx.fcitx5.android.input.bar.KawaiiBarStateMachine.TransitionEvent.PreeditUpdated
import org.fcitx.fcitx5.android.input.bar.KawaiiBarStateMachine.TransitionEvent.WindowDetached
import org.fcitx.fcitx5.android.input.bar.ui.CandidateUi
import org.fcitx.fcitx5.android.input.bar.ui.IdleUi
import org.fcitx.fcitx5.android.input.bar.ui.TitleUi
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.data.prefs.ExpandedCandidateStyle
import org.fcitx.fcitx5.android.input.candidates.expanded.window.BaseExpandedCandidateWindow
import org.fcitx.fcitx5.android.input.candidates.expanded.window.FlexboxExpandedCandidateWindow
import org.fcitx.fcitx5.android.input.candidates.expanded.window.GridExpandedCandidateWindow
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.clipboard.ClipboardWindow
import org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow
import org.fcitx.fcitx5.android.input.inline.InlineSuggestionPolicy
import org.fcitx.fcitx5.android.input.dependency.UniqueViewComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.input.preedit.PreeditUi
import org.fcitx.fcitx5.android.input.status.StatusAreaWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.utils.AppUtil
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.horizontalPadding
import timber.log.Timber

class KawaiiBarComponent internal constructor(
    internal val controls: ControlGestures
) : UniqueViewComponent<KawaiiBarComponent, FrameLayout>(),
    InputBroadcastReceiver {

    private val context by manager.context()
    private val theme by manager.theme()
    private val service by manager.inputMethodService()
    private val windowManager: InputWindowManager by manager.must()
    private val keyboardWindow: KeyboardWindow by manager.must()
    private val horizontalCandidate: HorizontalCandidateComponent by manager.must()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val popup: PopupComponent by manager.must()
    private val modes: InputModeController by manager.must()
    private val preeditEmptyState: PreeditEmptyStateComponent by manager.must()
    private val preeditComponent: PreeditComponent by manager.must()

    /** 用户反馈 ②：九键 preedit 在候选条左侧渲染（原独立条带在 IME 窗口里收不到触摸）。 */
    private val barPreedit: PreeditUi by lazy {
        PreeditUi(context, theme, setupTextView = {
            horizontalPadding = dp(2)
            // §13-B：与候选同高但略小（候选 20sp）。
            textSize = 17f
            // §13-B：与 26 键拼音提示对齐——次要文字色 + 下划线，不做浅底卡片。
            setTextColor(theme.barInk)
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        }).apply {
            root.visibility = View.GONE
            (root as? android.widget.LinearLayout)?.gravity = Gravity.CENTER_VERTICAL
            setMaxWidth(ctx.dp(220))
        }
    }


    private val prefs = AppPrefs.getInstance()

    private val clipboardSuggestion = prefs.clipboard.clipboardSuggestion
    private val clipboardItemTimeout = prefs.clipboard.clipboardItemTimeout
    private val expandedCandidateStyle by prefs.keyboard.expandedCandidateStyle
    private val toolbarNumRowOnPassword by prefs.keyboard.toolbarNumRowOnPassword

    private var clipboardTimeoutJob: Job? = null
    private val clipboardRevision = java.util.concurrent.atomic.AtomicLong()
    private data class ClipboardOffer(
        val entry: ClipboardEntry,
        val session: Long,
        val revision: Long,
        val connection: android.view.inputmethod.InputConnection,
        val expiresAt: Long? = null,
    )
    private var clipboardOffer: ClipboardOffer? = null

    private fun activeClipboardOffer(): ClipboardOffer? {
        val offer = clipboardOffer ?: return null
        return offer.takeIf {
            ClipboardSuggestionGate.accepts(
                it.session, service.inputSessionId, it.revision, clipboardRevision.get(),
                it.expiresAt, android.os.SystemClock.elapsedRealtime(),
                clipboardSuggestion.getValue() && prefs.clipboard.clipboardListening.getValue(),
                it.connection === service.currentInputConnection, isPasswordInput,
            )
        }
    }

    private fun clearClipboardSuggestion() {
        clipboardTimeoutJob?.cancel()
        clipboardTimeoutJob = null
        clipboardOffer = null
        isClipboardFresh = false
        idleUi.clipboardUi.clearSuggestion()
        evalIdleUiState()
    }

    private var isClipboardFresh: Boolean = false
    private var isInlineSuggestionPresent: Boolean = false
    private var isCapabilityFlagsPassword: Boolean = false
    private var isPasswordInput: Boolean = false
    private var isKeyboardLayoutNumber: Boolean = false

    @Keep
    private val onClipboardUpdateListener =
        ClipboardManager.OnClipboardUpdateListener { entry ->
            val revision = clipboardRevision.incrementAndGet()
            val session = service.inputSessionId
            service.lifecycleScope.launch {
                if (revision != clipboardRevision.get() || session != service.inputSessionId) return@launch
                val connection = service.currentInputConnection
                if (!prefs.clipboard.clipboardListening.getValue() || !clipboardSuggestion.getValue() || connection == null ||
                    !InlineSuggestionPolicy.shouldOffer(entry.text, true, isPasswordInput) ||
                    !ClipboardSuggestionGate.matchesField(service.currentInputEditorInfo?.inputType ?: 0,
                        entry.text, org.fcitx.fcitx5.android.data.clipboard.sync.VerificationCode
                            .extractForLocalFill(entry.text) != null)) {
                    clearClipboardSuggestion()
                    return@launch
                }
                clipboardOffer = ClipboardOffer(entry, session, revision, connection)
                idleUi.clipboardUi.showSuggestion(entry.text)
                isClipboardFresh = true
                launchClipboardTimeoutJob()
                evalIdleUiState()
            }
        }

    @Keep
    private val onClipboardSuggestionUpdateListener =
        ManagedPreference.OnChangeListener<Boolean> { _, it ->
            if (!it) {
                clipboardRevision.incrementAndGet()
                clearClipboardSuggestion()
            }
        }

    @Keep
    private val onClipboardTimeoutUpdateListener =
        ManagedPreference.OnChangeListener<Int> { _, _ ->
            when (idleUi.currentState) {
                IdleUi.State.Clipboard -> {
                    // renew timeout when clipboard suggestion is present
                    launchClipboardTimeoutJob()
                }
                else -> {}
            }
        }

    private fun launchClipboardTimeoutJob(startAt: Long = android.os.SystemClock.elapsedRealtime()) {
        clipboardTimeoutJob?.cancel()
        clipboardTimeoutJob = null
        val offer = clipboardOffer ?: return
        val timeout = ClipboardSuggestionGate.remainingMs(
            clipboardItemTimeout.getValue(), offer.entry.sensitive ||
                org.fcitx.fcitx5.android.data.clipboard.sync.VerificationCode.extractForLocalFill(offer.entry.text) != null,
            offer.entry.timestamp, System.currentTimeMillis()
        )
        val expiresAt = startAt + timeout
        clipboardOffer = offer.copy(expiresAt = expiresAt)
        val remaining = expiresAt - android.os.SystemClock.elapsedRealtime()
        if (remaining <= 0L) {
            clearClipboardSuggestion()
            return
        }
        clipboardTimeoutJob = service.lifecycleScope.launch {
            delay(remaining)
            clearClipboardSuggestion()
        }
    }

    private var emojiExpiry: Runnable? = null

    private fun cancelEmojiExpiry() {
        emojiExpiry?.let { idleUi.root.removeCallbacks(it) }
        emojiExpiry = null
    }

    internal fun onEditorHidden() {
        hideCandidateToolbar()
        controls.clear()
        cancelEmojiExpiry()
        org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation.endSession()
        if (idleUi.currentState == IdleUi.State.Emoji) evalIdleUiState()
    }

    internal fun refreshEmojiSuggestion() {
        cancelEmojiExpiry()
        val connection = service.currentInputConnection
        val remaining = if (connection == null) null else
            org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation.remainingMs(
                service.inputSessionId, service.directEditGeneration, connection = connection)
        val offer = if (remaining != null &&
            org.fcitx.fcitx5.android.input.InputToolPreferences.emojiRecommendEnabled(context))
            org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation.pendingSuggestion()
                ?.takeUnless { org.fcitx.fcitx5.android.input.candidates.HiddenCandidates.isHidden(it.emoji) }
        else null
        val eligible = EmojiIdlePolicy.show(
            offer != null, preeditEmptyState.isEmpty && barStateMachine.currentState != KawaiiBarStateMachine.State.Title &&
                service.isInputViewShown && idleUi.root.isAttachedToWindow,
            false, false, isClipboardFresh, isInlineSuggestionPresent,
            isPasswordInput, service.isEnglishKeyboardActive())
        if (eligible && offer != null && remaining != null) {
            val glyph = org.fcitx.fcitx5.android.input.popup.EmojiModifier.getPreferredTone(offer.emoji)
            idleUi.emojiSuggestionButton.text = glyph
            idleUi.emojiSuggestionButton.contentDescription =
                context.getString(R.string.i18n_input_emoji_recommend_title) + " " + glyph
            idleUi.updateState(IdleUi.State.Emoji)
            org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation.markShown()
            val expiry = Runnable { emojiExpiry = null; refreshEmojiSuggestion() }
            emojiExpiry = expiry
            idleUi.root.postDelayed(expiry, remaining)
        } else if (idleUi.currentState == IdleUi.State.Emoji) {
            evalIdleUiState()
        }
    }
    internal fun markSmallKeyboard(enabled: Boolean) = idleUi.markSmallKeyboard(enabled)
    private fun evalIdleUiState() {
        val connection = service.currentInputConnection
        val keepEmoji = idleUi.currentState == IdleUi.State.Emoji && connection != null &&
            org.fcitx.fcitx5.android.input.InputToolPreferences.emojiRecommendEnabled(context) &&
            org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation.remainingMs(
                service.inputSessionId, service.directEditGeneration, connection = connection) != null &&
            EmojiIdlePolicy.show(true, preeditEmptyState.isEmpty &&
                barStateMachine.currentState != KawaiiBarStateMachine.State.Title && service.isInputViewShown &&
                idleUi.root.isAttachedToWindow, false, false,
                isClipboardFresh, isInlineSuggestionPresent, isPasswordInput, service.isEnglishKeyboardActive())
        val newState = when {
            keepEmoji -> IdleUi.State.Emoji
            isClipboardFresh -> IdleUi.State.Clipboard
            isInlineSuggestionPresent -> IdleUi.State.InlineSuggestion
            isCapabilityFlagsPassword && !isKeyboardLayoutNumber -> IdleUi.State.NumberRow
            isPasswordInput -> IdleUi.State.Empty
            else -> IdleUi.State.Toolbar
        }
        if (newState == idleUi.currentState) return
        idleUi.updateState(newState)
    }

    private val hideKeyboardCallback = View.OnClickListener {
        service.requestHideSelf(0)
    }

    private val swipeDownHideKeyboardCallback = CustomGestureView.OnGestureListener { _, e ->
        if (e.type == CustomGestureView.GestureType.Up && e.totalY > 0) {
            service.requestHideSelf(0)
            true
        } else false
    }

    private val switchToVoiceInputCallback = View.OnClickListener {
        modes.voice()
    }

    /**
     * 「隐藏工具栏-显示语音输入按钮」: with the toolbar hidden the bar is the only place a voice
     * entry can live, so the right-hand navigation key doubles as the voice input key while this
     * preference is on. The preference existed in settings before but nothing read it, which is
     * why the button always hid the IME no matter how the switch was set.
     */
    private val voiceInputButtonListener = ManagedPreference.OnChangeListener<Boolean> { _, _ ->
        applyVoiceInputButton()
    }

    private fun applyVoiceInputButton() {
        val enabled = !translating && VoiceInputButtonPolicy.showsVoiceInput(
            prefs.keyboard.showVoiceInputButton.getValue(),
            isPasswordInput
        )
        idleUi.setHideKeyboardIsVoiceInput(
            enabled,
            if (enabled) switchToVoiceInputCallback else hideKeyboardCallback
        )
    }

    private val idleUi: IdleUi by lazy {
        IdleUi(context, theme, popup, commonKeyActionListener).apply {
            emojiSuggestionButton.setOnClickListener {
                val connection = service.currentInputConnection
                val valid = connection != null && preeditEmptyState.isEmpty && !isPasswordInput &&
                    !service.isEnglishKeyboardActive() &&
                    org.fcitx.fcitx5.android.input.InputToolPreferences.emojiRecommendEnabled(context) &&
                    org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation.remainingMs(
                        service.inputSessionId, service.directEditGeneration, connection = connection) != null
                val offer = if (valid) org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation.consumePending() else null
                cancelEmojiExpiry()
                evalIdleUiState()
                if (offer != null) {
                    service.commitText(org.fcitx.fcitx5.android.input.popup.EmojiModifier.getPreferredTone(offer.emoji))
                }
            }
            smallKeyboardButton.apply {
                markSmallKeyboard(service.tabletSmallKeyboardMode())
                setOnClickListener {
                    val enable = !service.tabletSmallKeyboardMode()
                    service.setTabletSmallKeyboardMode(enable)
                    markSmallKeyboard(enable)
                }
            }
            hideKeyboardButton.apply {
                setOnClickListener(hideKeyboardCallback)
                swipeEnabled = true
                swipeThresholdY = dp(HEIGHT.toFloat())
                onGestureListener = swipeDownHideKeyboardCallback
            }
            buttonsUi.apply {
                themeButton.contentDescription = context.getString(R.string.i18n_m2_bar_character_desc)
                val characterKey = KeyRef("bar", "t-penguin")
                var lastCharacterTap = 0L
                themeButton.setOnClickListener {
                    val now = android.os.SystemClock.uptimeMillis()
                    val bindings = KeyBindings.forKey(context, characterKey)
                    val nativeDouble = KeyGesture.DOUBLE !in bindings && !BarGesturePolicy.multiTapEnabled(bindings)
                    val doubleTap = nativeDouble && lastCharacterTap > 0 &&
                        now - lastCharacterTap < android.view.ViewConfiguration.getDoubleTapTimeout()
                    lastCharacterTap = if (doubleTap || !nativeDouble) 0L else now
                    org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.inputFeedback(if (doubleTap)
                        org.fcitx.fcitx5.android.data.theme.CharacterCoordinator.Feedback.HEADPHONES
                    else org.fcitx.fcitx5.android.data.theme.CharacterCoordinator.Feedback.WAVE)
                }
                themeButton.setOnLongClickListener {
                    commonKeyActionListener.holdButton("penguin") {
                        lastCharacterTap = 0L
                        val session = service.inputSessionId
                        val connection = service.currentInputConnection
                        fun current() = session == service.inputSessionId && connection === service.currentInputConnection
                        try {
                            val dialog = org.fcitx.fcitx5.android.input.dialog.PenguinThemeDialog.build(context, ::current) {
                                org.fcitx.fcitx5.android.utils.AppUtil.launchMainToThemeList(context)
                            }
                            service.showDialog(dialog)
                        } catch (e: Exception) {
                            android.util.Log.e("PenguinTheme", "Theme picker could not open", e)
                            if (current()) android.widget.Toast.makeText(context, context.getString(R.string.i18n_m2_bar_theme_failed), android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }
                clipboardButton.setOnClickListener {
                    windowManager.attachWindow(ClipboardWindow())
                }
                refreshLayoutLabel(modes.currentChineseLayout())
                layoutButton.setOnClickListener { button ->
                    org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(button)
                    modes.toggleLayout()
                    refreshLayoutLabel(modes.currentChineseLayout())
                }
                linkButton.setOnClickListener {
                    org.fcitx.fcitx5.android.utils.AppUtil.launchMainToClipboardSync(context)
                }
                translationButton.setOnClickListener { service.toggleTranslation() }
                inkModeButton.setOnClickListener { modes.toggleHandwritingSurface() }
                calculatorButton.setOnClickListener { modes.calculator() }
                nightButton.setOnClickListener { runLiftTool(ToolbarLayout.NIGHT_ID) }
                systemSettingsButton.setOnClickListener { runLiftTool(ToolbarLayout.SYSTEM_SETTINGS_ID) }
                voiceButton.setOnClickListener { showVoicePanel() }
                moreButton.setOnClickListener { windowManager.attachWindow(StatusAreaWindow()) }
                for ((id, button) in mapOf(
                    "more" to moreButton, "layout" to layoutButton, "translation" to translationButton,
                    "clipboard" to clipboardButton, "calculator" to calculatorButton, "voice" to voiceButton,
                    ToolbarLayout.NIGHT_ID to nightButton, ToolbarLayout.SYSTEM_SETTINGS_ID to systemSettingsButton,
                    "link" to linkButton, "ink-mode" to inkModeButton
                )) {
                    button.setOnLongClickListener { commonKeyActionListener.holdButton(id) }
                    controls.bind(button, KeyRef("bar", "t-$id"))
                }
                controls.bind(themeButton, characterKey, original = { gesture ->
                    when (gesture) {
                        KeyGesture.TAP -> themeButton.performClick()
                        KeyGesture.HOLD -> themeButton.performLongClick()
                        KeyGesture.DOUBLE -> org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.inputFeedback(
                            org.fcitx.fcitx5.android.data.theme.CharacterCoordinator.Feedback.HEADPHONES)
                        else -> Unit
                    }
                })
            }
            clipboardUi.fillCodeButton.setOnClickListener {
                // Revalidate the current offer and derive the code again at the moment of the tap.
                val code = activeClipboardOffer()?.entry?.text?.let {
                    org.fcitx.fcitx5.android.data.clipboard.sync.VerificationCode.extractForLocalFill(it)
                }
                if (code != null) service.commitText(code)
                clearClipboardSuggestion()
            }
            clipboardUi.sendCodeButton.setOnClickListener {
                val text = activeClipboardOffer()?.entry?.text
                if (text.isNullOrBlank() || !org.fcitx.fcitx5.android.ui.clipboard.ClipboardShareActivity.open(
                        context, android.content.ClipData.newPlainText("Seesea", text)
                    )
                ) {
                    android.widget.Toast.makeText(context, R.string.i18n_m2_bar_send_failed, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            clipboardUi.bindSuggestionActions(
                onClick = {
                    activeClipboardOffer()?.let { service.commitText(it.entry.text) }
                    clearClipboardSuggestion()
                },
                onLongClick = {
                    activeClipboardOffer()?.entry?.let {
                        // Starting the edit activity from an IME window can fail if the target
                        // activity is missing or the process is being torn down; never crash
                        // the keyboard because of it.
                        runCatching { AppUtil.launchClipboardEdit(context, it.id, true) }
                            .onFailure { error -> timber.log.Timber.w(error, "Clipboard edit activity could not be started") }
                    }
                },
            )
        }
    }

    private val candidateUi by lazy {
        CandidateUi(context, theme, horizontalCandidate.view).apply {
            val tools = CandidateToolRow(
                this, { translating }, controls,
                layoutName = { idleUi.buttonsUi.layoutButton.text.toString() },
                activate = { id, gesture ->
                    when (gesture) {
                        KeyGesture.TAP -> if (id == "penguin") runCustomCharacter() else runLiftTool(id)
                        KeyGesture.HOLD -> if (id == "penguin") idleUi.buttonsUi.themeButton.performLongClick()
                            else commonKeyActionListener.holdButton(id)
                        KeyGesture.DOUBLE -> if (id == "penguin") org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.inputFeedback(
                            org.fcitx.fcitx5.android.data.theme.CharacterCoordinator.Feedback.HEADPHONES)
                        else -> Unit
                    }
                }
            )
            candidateTools = tools
            toolbarButton.setOnClickListener {
                openedAtKey = service.keyDispatchEpoch
                tools.toggle()
            }
            toolbarButton.setOnLongClickListener {
                tools.dismiss()
                commonKeyActionListener.holdButton("more")
            }
            controls.bind(toolbarButton, KeyRef("bar", "dots"), slide = tools,
                capture = { openedAtKey = service.keyDispatchEpoch }, beforeCustom = { tools.dismiss() })
            expandButton.setOnLongClickListener { commonKeyActionListener.holdButton("expand") }
            controls.bind(expandButton, KeyRef("bar", "expand"), original = { gesture ->
                when (gesture) {
                    KeyGesture.TAP -> toggleExpandedCandidates()
                    KeyGesture.HOLD -> expandButton.performLongClick()
                    KeyGesture.DOWN -> service.requestHideSelf(0)
                    else -> Unit
                }
            })
            expandButton.apply {
                swipeEnabled = true
                swipeThresholdY = dp(HEIGHT.toFloat())
                onGestureListener = swipeDownHideKeyboardCallback
            }
        }
    }

    private var candidateTools: CandidateToolRow? = null
    private var openedAtKey = -1L

    internal fun runCustomCharacter() {
        if (ThemeManager.isCharacter()) idleUi.buttonsUi.themeButton.performClick()
    }

    internal fun beforeControlDown(event: android.view.MotionEvent): Boolean {
        candidateTools?.let { return it.beforeDown(event) }
        controls.beforeDown(event)
        return false
    }

    internal fun hideCandidateToolbar(): Boolean = candidateTools?.dismiss() == true

    fun onCompositionEdited() {
        // The same preedit can be reported again as candidate scores settle. It is not a key.
        if (candidateTools?.showing == true && openedAtKey != service.keyDispatchEpoch) hideCandidateToolbar()
    }

    private val titleUi by lazy {
        TitleUi(context, theme)
    }

    private val barStateMachine = KawaiiBarStateMachine.new {
        switchUiByState(it)
    }

    val expandButtonStateMachine = ExpandButtonStateMachine.new {
        when (it) {
            ClickToAttachWindow -> {
                setExpandButtonToAttach()
                setExpandButtonEnabled(true)
            }
            ClickToDetachWindow -> {
                setExpandButtonToDetach()
                setExpandButtonEnabled(true)
            }
            Hidden -> {
                setExpandButtonEnabled(false)
            }
        }
    }

    // set expand candidate button to create expand candidate
    private fun setExpandButtonToAttach() {
        candidateUi.expandButton.setOnClickListener {
            Timber.d("candidates expand open")
            // Re-publish the live offset first: the window replays the last emission, which may be
            // a stale 0 from an empty strip and would close the window immediately.
            horizontalCandidate.resyncExpandedOffset()
            val expanded = when (expandedCandidateStyle) {
                ExpandedCandidateStyle.Grid -> GridExpandedCandidateWindow()
                ExpandedCandidateStyle.Flexbox -> FlexboxExpandedCandidateWindow()
            }
            // Nine-key candidates are produced by the keyboard itself, not by the engine, so the
            // expanded window must ask the keyboard to select / delete instead of the input context.
            (keyboardWindow.activeKeyboard as? NineKeySentenceKeyboard)?.let {
                expanded.localCandidateController = it
            }
            windowManager.attachWindow(expanded)
        }
        candidateUi.expandButton.setIcon(R.drawable.ic_baseline_expand_more_24)
        candidateUi.expandButton.contentDescription = context.getString(R.string.expand_candidates_list)
    }

    // set expand candidate button to close expand candidate
    private fun setExpandButtonToDetach() {
        candidateUi.expandButton.setOnClickListener {
            Timber.d("candidates expand close")
            val expanded = windowManager.currentInputWindow as? BaseExpandedCandidateWindow<*>
            if (expanded?.deferCollapseDuringRewrite() == true) return@setOnClickListener
            windowManager.attachWindow(KeyboardWindow)
        }
        candidateUi.expandButton.setIcon(R.drawable.ic_baseline_expand_less_24)
        candidateUi.expandButton.contentDescription = context.getString(R.string.hide_candidates_list)
    }

    // should be used with setExpandButtonToAttach or setExpandButtonToDetach
    private fun setExpandButtonEnabled(enabled: Boolean) {
        // §12: 用 alpha/clickable 显隐，避免 GONE/VISIBLE 反复触发 0×0 布局。
        candidateUi.setExpandVisible(enabled)
    }

    /**
     * Swipe-to-expand entry point for the nine-key side column. It reuses the exact expand
     * button listener instead of duplicating the expanded-window construction.
     */
    fun toggleExpandedCandidates() {
        if (candidateUi.expandButton.isEnabled) {
            candidateUi.expandButton.performClick()
        }
    }

    internal var onLiftContentChanged: (() -> Unit)? = null

    internal fun collapseForLift(mainKeyboard: Boolean): Boolean =
        CandidateStripPolicy.collapseIdle(true, mainKeyboard, translating,
            !preeditEmptyState.isEmpty, localStripVisible || hasLocalCandidates(), isInlineSuggestionPresent)

    private fun switchUiByState(state: KawaiiBarStateMachine.State) {
        onLiftContentChanged?.invoke()
        val presented = if (state == KawaiiBarStateMachine.State.Title) state else {
            // Keep the strip in sync with the live composition and keyboard-local candidates.
            val showCandidates = CandidateStripPolicy.showStrip(
                preeditEmptyState.isEmpty, engineCandidatesPresent, hasLocalCandidates()
            )
            if (!showCandidates)
                KawaiiBarStateMachine.State.Idle
            else KawaiiBarStateMachine.State.Candidate
        }
        if (presented != KawaiiBarStateMachine.State.Candidate) hideCandidateToolbar()
        val index = presented.ordinal
        if (barAnimator.displayedChild == index) return
        val new = barAnimator.getChildAt(index)
        if (new != titleUi.root) {
            titleUi.setReturnButtonOnClickListener { }
            titleUi.setTitle("")
            titleUi.removeExtension()
        }
        barAnimator.displayedChild = index
    }

    private val backgroundImage by lazy { CandidateBarBackgroundView(context, clippedByParent = true) }
    val glassSurface by lazy { View(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO } }
    private val contrastLayer by lazy {
        View(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    }
    private var backgroundRevision: String? = null
    private var backgroundLoad: Job? = null
    private var customBackgroundPresent = false
    private var systemBlurPresent = false
    private fun updateGlassAlpha(palette: Theme = theme) {
        val unified = ThemeManager.glassActive
        // Let the continuous keyboard backdrop paint the entire strip in glass mode.
        // Keep the user's independent background for switching back to flat mode.
        val layerVisibility = if (unified) View.GONE else View.VISIBLE
        backgroundImage.visibility = layerVisibility
        glassSurface.visibility = layerVisibility
        contrastLayer.visibility = layerVisibility
        if (unified) return
        val alpha = if (systemBlurPresent) .55f else if (customBackgroundPresent) .7f else 1f
        glassSurface.alpha = alpha
        contrastLayer.setBackgroundColor(palette.barWash(alpha))
    }
    private val systemBackdrop: BackdropController? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            SystemCandidateBlurController(service, view.parent as? View ?: view) { active ->
                systemBlurPresent = active
                updateGlassAlpha()
            }
        else null
    }
    fun stopSystemBackdrop() { systemBackdrop?.stop() }

    private val barAnimator by lazy {
        ToolbarPageAnimator(context).apply {
            add(idleUi.root, lParams(matchParent, matchParent))
            add(candidateUi.root, lParams(matchParent, matchParent))
            add(titleUi.root, lParams(matchParent, matchParent))
        }
    }

    private var localStripVisible = false
    internal fun showLocalStrip(strip: View, show: Boolean) {
        if (strip.parent !== view) return
        strip.visibility = if (show) View.VISIBLE else View.GONE
        localStripVisible = show
        onLiftContentChanged?.invoke()
        barAnimator.visibility = if (show) View.INVISIBLE else View.VISIBLE
    }

    internal val translationSpeakers
        get() = listOf(idleUi.speaker, candidateUi.speaker)

    private var translating = false

    internal fun setTranslating(active: Boolean) {
        if (active == translating) return
        translating = active
        updateGlassAlpha()
        hideCandidateToolbar()
        idleUi.buttonsUi.translating = active
        applyVoiceInputButton()
        val params = barAnimator.layoutParams as FrameLayout.LayoutParams
        params.marginStart = if (active && !ThemeManager.glassActive) context.dp(LANGUAGE_WIDTH) else 0
        params.marginEnd = if (active && !ThemeManager.glassActive) context.dp(8) else 0
        params.height = if (active) context.dp(HEIGHT) else android.view.ViewGroup.LayoutParams.MATCH_PARENT
        params.gravity = if (active) android.view.Gravity.BOTTOM else android.view.Gravity.NO_GRAVITY
        barAnimator.layoutParams = params
    }

    private var borrowedCandidateView: android.view.View? = null

    /** §12：给候选组件打日志用——展开槽当前可见性与宽度（-1 表示未布置）。 */
    internal fun expandSlotDebug(): String {
        candidateUi.ensureExpandSlotWidth()
        val slot = candidateUi.expandButton
        val visible = slot.visibility == android.view.View.VISIBLE
        return "visible=$visible size=${candidateUi.expandSlotLayout()}"
    }
    private var candidateViewParent: android.view.ViewGroup? = null
    private var candidateViewIndex = -1
    private var candidateViewParams: android.view.ViewGroup.LayoutParams? = null

    /**
     * Hands the live candidate list to another window (the voice panel). The bar keeps the slot and
     * lays the view back into it through [releaseCandidateView].
     */
    internal fun takeCandidateView(): android.view.View? {
        hideCandidateToolbar()
        borrowedCandidateView?.let { return it }
        val view = horizontalCandidate.view
        val parent = view.parent as? android.view.ViewGroup ?: return null
        candidateViewParent = parent
        candidateViewIndex = parent.indexOfChild(view)
        candidateViewParams = view.layoutParams
        parent.removeView(view)
        borrowedCandidateView = view
        return view
    }

    internal fun releaseCandidateView() {
        val view = borrowedCandidateView ?: return
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        val parent = candidateViewParent
        val params = candidateViewParams
        if (parent != null && params != null) {
            view.layoutParams = params
            parent.addView(view, candidateViewIndex.coerceIn(0, parent.childCount), params)
        }
        borrowedCandidateView = null
        candidateViewParent = null
        candidateViewIndex = -1
        candidateViewParams = null
    }

    override val view: FrameLayout by lazy {
        object : FrameLayout(context) {
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                post { if (isAttachedToWindow && ThemeManager.inputSessionActive) { systemBackdrop?.start() } }
            }
            override fun onDetachedFromWindow() {
                hideCandidateToolbar()
                clearInlineSuggestions()
                systemBackdrop?.stop()
                super.onDetachedFromWindow()
            }
            override fun onVisibilityChanged(changedView: View, visibility: Int) {
                super.onVisibilityChanged(changedView, visibility)
                if (isAttachedToWindow) { systemBackdrop?.refresh() }
            }
            override fun onWindowVisibilityChanged(visibility: Int) {
                super.onWindowVisibilityChanged(visibility)
                if (isAttachedToWindow) { systemBackdrop?.refresh() }
            }
        }.apply {
            add(backgroundImage, lParams(matchParent, matchParent))
            add(glassSurface, lParams(matchParent, matchParent))
            add(contrastLayer, lParams(matchParent, matchParent))
            theme.bind(contrastLayer) { _, palette -> updateGlassAlpha(palette) }
            add(barAnimator, lParams(matchParent, matchParent))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> systemBackdrop?.refresh() }
        }
    }

    /**
     * Opens the full voice panel (VoiceWindow) instead of the retired one-line inline row.
     * Both the toolbar voice key and the long-press comma menu route here.
     */
    internal fun showVoicePanel() {
        modes.voice()
    }

    private fun refreshCustomBackground() {
        val revision = CandidateBarBackgroundStore.revision(context)
        backgroundImage.refreshBlur()
        if (backgroundRevision == revision) return
        backgroundRevision = revision
        backgroundLoad?.cancel()
        backgroundLoad = service.lifecycleScope.launch {
            val image = withContext(Dispatchers.IO) { CandidateBarBackgroundStore.read(context) }
            if (CandidateBarBackgroundStore.revision(context) != revision) return@launch
            backgroundImage.setImageBitmap(image)
            customBackgroundPresent = image != null
            updateGlassAlpha()
            backgroundImage.refreshBlur()
        }
    }

    override fun onScopeSetupFinished(scope: DynamicScope) {
        preeditComponent.bindMirror(barPreedit) {
            onCompositionEdited()
        }
        ClipboardManager.lastEntry?.let {
            if (ClipboardSuggestionGate.remainingMs(clipboardItemTimeout.getValue(),
                    it.sensitive, it.timestamp, System.currentTimeMillis()) > 0L) {
                onClipboardUpdateListener.onUpdate(it)
            }
        }
        ClipboardManager.addOnUpdateListener(onClipboardUpdateListener)
        clipboardSuggestion.registerOnChangeListener(onClipboardSuggestionUpdateListener)
        prefs.clipboard.clipboardListening.registerOnChangeListener(onClipboardSuggestionUpdateListener)
        clipboardItemTimeout.registerOnChangeListener(onClipboardTimeoutUpdateListener)
        prefs.keyboard.showVoiceInputButton.registerOnChangeListener(voiceInputButtonListener)
    }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        cancelEmojiExpiry()
        // A new session must not inherit a running dictation from the previous field: stop the
        // recorder and give the bar page back.
        updateGlassAlpha()
        if (!ThemeManager.glassActive) refreshCustomBackground()
        systemBackdrop?.start()
        hideCandidateToolbar()
        controls.clear()
        barStateMachine.setBooleanState(PreeditEmpty, true)
        barStateMachine.setBooleanState(CandidateEmpty, true)
        if (barStateMachine.currentState != KawaiiBarStateMachine.State.Title) barStateMachine.unsafeJump(KawaiiBarStateMachine.State.Idle)
        isCapabilityFlagsPassword = toolbarNumRowOnPassword && capFlags.has(CapabilityFlag.Password)
        isPasswordInput = capFlags.has(CapabilityFlag.Password) ||
            org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow.isPassword(info)
        // Every editor session invalidates previously displayed or queued clipboard content.
        clipboardRevision.incrementAndGet()
        clearClipboardSuggestion()
        clearInlineSuggestions()
        // 「隐藏工具栏-显示语音输入按钮」: the navigation key becomes the voice input key when the
        // preference is on, so the toolbar can stay hidden and dictation is still one tap away.
        applyVoiceInputButton()
        idleUi.markSmallKeyboard(service.tabletSmallKeyboardMode())
        evalIdleUiState()
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        val effectiveEmpty = CandidateStripPolicy.effectivePreeditEmpty(empty, hasLocalCandidates())
        barStateMachine.push(PreeditUpdated, PreeditEmpty to effectiveEmpty)
        if (effectiveEmpty) {
            // Candidate events can lag behind a committed editor. Clear *presentation*
            // immediately rather than waiting for another native candidate update.
            barStateMachine.push(CandidatesUpdated, CandidateEmpty to true)
        }
        switchUiByState(barStateMachine.currentState)
        if (effectiveEmpty) refreshEmojiSuggestion()
        else {
            org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation.clearPending()
            cancelEmojiExpiry()
            if (idleUi.currentState == IdleUi.State.Emoji) evalIdleUiState()
        }
    }

    override fun onSelectionUpdate(start: Int, end: Int) {
        if (idleUi.currentState == IdleUi.State.Emoji) refreshEmojiSuggestion()
    }

    /**
     * Whether the engine currently offers candidates for the live composition. Cached so the
     * strip can be re-evaluated when only keyboard-local candidates change.
     */
    private var engineCandidatesPresent = false

    /**
     * Item 36: the nine-key keyboard can hold choices (or an active composition) while the
     * engine has no preedit/candidates; the strip must still be shown for the placeholder chip.
     * 邮箱后缀也是「本地候选」：`@` 刚上屏时 preedit 与引擎候选都为空，若不算在这里，
     * [CandidateStripPolicy.showStrip] 会直接把整条 strip 收掉，后缀根本没机会渲染。
     */
    private fun hasLocalCandidates(): Boolean =
        NineKeyLocalCandidates.texts().isNotEmpty() ||
            NineKeyLocalCandidates.preedit() != null ||
            NineKeyLocalCandidates.placeholder() != null ||
            org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions.isArmed() ||
            service.currentArithmeticOffer() != null

    /**
     * Re-evaluate candidate-strip visibility from the engine state; engine-only candidates follow
     * [ComposingCandidatePolicy].
     */
    fun refreshCandidateStrip() {
        val show = CandidateStripPolicy.showStrip(
            preeditEmptyState.isEmpty, engineCandidatesPresent, hasLocalCandidates()
        )
        val effectiveEmpty = CandidateStripPolicy.effectivePreeditEmpty(
            preeditEmptyState.isEmpty, hasLocalCandidates()
        )
        if (android.util.Log.isLoggable("SeeseaFrames", android.util.Log.DEBUG)) {
            Timber.d(
                "bar strip engine=%s preeditEmpty=%s show=%s",
                engineCandidatesPresent, preeditEmptyState.isEmpty, show
            )
        }
        barStateMachine.push(PreeditUpdated, PreeditEmpty to effectiveEmpty)
        barStateMachine.push(CandidatesUpdated, CandidateEmpty to !show)
        switchUiByState(barStateMachine.currentState)
    }

    override fun onCandidateUpdate(data: CandidateListEvent.Data) {
        engineCandidatesPresent = data.candidates.isNotEmpty()
        refreshCandidateStrip()
    }

    override fun onWindowAttached(window: InputWindow) {
        hideCandidateToolbar()
        when (window) {
            is InputWindow.ExtendedInputWindow<*> -> {
                titleUi.setTitle(window.title)
                window.onCreateBarExtension()?.let { titleUi.addExtension(it, window.showTitle) }
                titleUi.setReturnButtonOnClickListener {
                    if (window is StatusAreaWindow) windowManager.attachWindow(KeyboardWindow)
                    else modes.returnToMode()
                }
                barStateMachine.push(ExtendedWindowAttached)
            }
            else -> {}
        }
    }

    override fun onWindowDetached(window: InputWindow) {
        barStateMachine.push(WindowDetached)
        if (window is org.fcitx.fcitx5.android.input.picker.PickerWindow) {
            service.traceArithmeticOffer {
                "pickerDetached offer=${service.currentArithmeticOffer() != null} bar=${barStateMachine.currentState} shown=${barAnimator.displayedChild}"
            }
        }
    }

    @get:RequiresApi(Build.VERSION_CODES.R)
    private val inlineRenderer: InlineSuggestionRenderer by lazy {
        InlineSuggestionRenderer(context, service, { idleUi.inlineSuggestionsBar }) { visible ->
            isInlineSuggestionPresent = visible
            onLiftContentChanged?.invoke()
            evalIdleUiState()
        }
    }

    private fun clearInlineSuggestions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) inlineRenderer.clear()
        else evalIdleUiState()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean =
        inlineRenderer.handleInlineSuggestions(response)

    companion object {
        const val HEIGHT = DesignTokens.Size.touchTarget
        internal const val LANGUAGE_WIDTH = 48
    }

    internal fun chooseAppearance() {
        ToolbarActions.chooseAppearance(context, service) { idleUi.buttonsUi.refreshAppearance() }
    }

    internal fun runLiftTool(id: String) {
        val buttons = idleUi.buttonsUi
        when (id) {
            "penguin" -> org.fcitx.fcitx5.android.utils.AppUtil.launchMainToThemeList(context)
            "layout" -> buttons.layoutButton.performClick()
            "translation" -> buttons.translationButton.performClick()
            "clipboard" -> buttons.clipboardButton.performClick()
            "calculator" -> buttons.calculatorButton.performClick()
            "link" -> buttons.linkButton.performClick()
            "voice" -> buttons.voiceButton.performClick()
            "settings" -> {
                service.requestResumeAfterExternalActivity()
                AppUtil.launchSettingsHome(context)
            }
            "more" -> buttons.moreButton.performClick()
            "ink-mode" -> if (modes.handwritingAdded()) buttons.inkModeButton.performClick()
            ToolbarLayout.NIGHT_ID -> ToolbarActions.toggleAppearance()
            ToolbarLayout.SYSTEM_SETTINGS_ID -> ToolbarActions.openSystemSettings(service)
            "manager" -> org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences.showDialog(context) {
                service.showDialog(it)
            }
        }
    }

    internal fun refreshChineseLabel() {
        idleUi.buttonsUi.refreshLayoutLabel(modes.currentChineseLayout())
    }

    fun onKeyboardLayoutSwitched(isNumber: Boolean, nineKey: Boolean) {
        isKeyboardLayoutNumber = isNumber
        refreshChineseLabel()
        evalIdleUiState()
    }

}
