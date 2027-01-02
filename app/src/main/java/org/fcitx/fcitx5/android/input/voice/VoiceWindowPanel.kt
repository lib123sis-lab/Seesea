/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.theme.GlassSurface
import org.fcitx.fcitx5.android.data.theme.ToolPhase

import org.fcitx.fcitx5.android.R
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.HorizontalScrollView
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.keyboard.EmbeddedKeyboardSurface
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import android.widget.FrameLayout
import org.fcitx.fcitx5.android.input.dependency.fcitx
import androidx.core.view.doOnPreDraw
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.ui.common.materialThemedContext
import org.mechdancer.dependency.manager.must

import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.ScopeEventHandler
import org.mechdancer.dependency.manager.DependencyManager
import org.fcitx.fcitx5.android.input.dependency.context

/** The status area, optional keyboard and borrowed candidate bar share this layout lifetime. */
internal class VoiceWindowPanel(
    manager: DependencyManager,
    private val inline: Boolean,
    private val current: () -> Boolean,
    private val active: () -> Boolean,
    private val start: () -> Unit,
    private val retryVoice: () -> Unit,
) : InputBroadcastReceiver, Dependent, ScopeEventHandler by manager {
    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)

    val context by manager.context()
    val service by manager.inputMethodService()
    val insertionGuard = VoiceInsertGuard()
    private val theme by manager.theme()
    val materialContext by lazy { materialThemedContext(context, theme) }
    private val fcitx by manager.fcitx()
    private val actions: CommonKeyActionListener by manager.must()
    val popup: PopupComponent by manager.must()
    val windows: InputWindowManager by manager.must()
    private val returnKey: ReturnKeyDrawableComponent by manager.must()
    private lateinit var keyboard: EmbeddedKeyboardSurface
    private val pinyinCandidates = VoicePinyinCandidates()
    val preeditState: PreeditEmptyStateComponent by manager.must()
    private val bar: KawaiiBarComponent by manager.must()
    private lateinit var candidateRow: LinearLayout
    private lateinit var candidateScroll: HorizontalScrollView
    private lateinit var candidateHost: FrameLayout
    private var borrowedCandidate: View? = null
    private lateinit var statusScroll: ScrollView
    private var statusViewportHeightPx = 0
    private val punctuation: org.fcitx.fcitx5.android.input.broadcast.PunctuationComponent by manager.must()
    val additionalHeightPx: Int
        get() = statusViewportHeightPx + when {
            ::candidateHost.isInitialized && candidateHost.visibility == View.VISIBLE -> dp(48)
            ::candidateScroll.isInitialized && candidateScroll.visibility == View.VISIBLE -> dp(48)
            else -> 0
        }
    var panelDrawn = false
    private var companionArt: org.fcitx.fcitx5.android.data.theme.MascotArtworkView? = null
    private val voiceRecovery get() = controls.voiceRecovery
    private val retryVoiceButton get() = controls.retryVoiceButton
    private val copyDraftButton get() = controls.copyDraftButton
    private var recoveryAction: (() -> Unit)? = null
    var dismissChoices: (() -> Unit)? = null
        private set

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    lateinit var controls: VoiceControlPanel
        private set
    val initialized get() = ::controls.isInitialized
    private val transcript get() = controls.transcript

    private lateinit var editor: VoiceDraftEditor
    private val live get() = editor.live

    fun create(editor: VoiceDraftEditor, onRecordClick: () -> Unit, cancelDictation: () -> Unit): View {
        this.editor = editor
        statusViewportHeightPx = dp(76)
        controls = VoiceControlPanel(
            context, materialContext, theme, inline,
            showOptions = { if (current()) editor.showTranscriptOptions(it) },
            onRecordClick = onRecordClick,
            cancelDictation = cancelDictation,
            retry = { (recoveryAction ?: retryVoice)() },
            copyVoiceDraft = editor::copyVoiceDraft
        )
        companionArt = controls.companionArt
        if (!inline) keyboard = EmbeddedKeyboardSurface(context, theme,
            KeyActionListener { action, source ->
                if (current() && !insertionGuard.busy() && editor.resumeTyping()) {
                    rockTyping()
                    actions.listener.onKeyAction(action,source)
                }
            },
            popup.listener, canUsePinyin = { current() }) { layout ->
                (windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow).switchLayout(layout)
                windows.attachWindow(KeyboardWindow)
            }
        candidateRow = LinearLayout(materialContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        candidateScroll = HorizontalScrollView(materialContext).apply {
            isHorizontalScrollBarEnabled = false
            addView(candidateRow)
            contentDescription = context.getString(R.string.i18n_input_voice_pinyin_candidates_desc)
            visibility = View.GONE
        }
        transcript.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (current() && preeditState.isEmpty) {
                    editor.preview(s)
                    refreshTranscriptFallback()
                }
            }
        })
        statusScroll = ScrollView(materialContext).apply { addView(controls.panel) }
        return LinearLayout(materialContext).apply {
            orientation = LinearLayout.VERTICAL
            // InputWindowManager owns the root surface. Keep the candidate children on the same photo.
            addView(statusScroll, LinearLayout.LayoutParams(-1, statusViewportHeightPx))
            addView(candidateScroll, LinearLayout.LayoutParams(-1, dp(48)))
            GlassSurface.bind(candidateScroll, theme, directInput = true)
            candidateHost = FrameLayout(materialContext).apply { visibility = View.GONE }
            GlassSurface.bind(candidateHost, theme, directInput = true)
            addView(candidateHost, LinearLayout.LayoutParams(-1, dp(48)))
            if (!inline) addView(keyboard, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    fun clearCandidates() {
        pinyinCandidates.clear()
        if (::candidateRow.isInitialized) candidateRow.removeAllViews()
        setCandidateRowVisible(false)
    }

    private fun setCandidateRowVisible(visible: Boolean) {
        if (::candidateScroll.isInitialized) setRowVisible(candidateScroll, visible)
    }

    private fun setCandidateHostVisible(visible: Boolean) {
        if (::candidateHost.isInitialized) setRowVisible(candidateHost, visible)
    }

    private fun setRowVisible(row: View, visible: Boolean) {
        val target = if (visible) View.VISIBLE else View.GONE
        if (row.visibility == target) return
        row.visibility = target
        row.post { if (current()) windows.onAdditionalHeightChanged?.invoke() }
    }

    /** Shows the ordinary bar's real candidate list while the voice window is open. */
    private fun takeCandidateBar() {
        val view = bar.takeCandidateView() ?: return
        borrowedCandidate = view
        candidateHost.removeAllViews()
        candidateHost.addView(view, FrameLayout.LayoutParams(-1, dp(48), Gravity.CENTER_VERTICAL))
        setCandidateHostVisible(false)
        setCandidateRowVisible(false)
        if (current()) windows.onAdditionalHeightChanged?.invoke()
    }

    fun releaseCandidateBar() {
        if (borrowedCandidate == null) return
        candidateHost.removeAllViews()
        borrowedCandidate = null
        bar.releaseCandidateView()
        candidateHost.visibility = View.GONE
    }

    fun showVoiceRecovery(
        canRetry: Boolean = true,
        canCopy: Boolean = true,
        kind: VoiceFailureKind? = null,
    ) {
        if (!::controls.isInitialized) return
        companionArt?.showPhase(ToolPhase.ERROR)
        retryVoiceButton.text = context.getString(
            if (kind != null) VoiceFailurePlan.actionRes(kind) else R.string.i18n_input_voice_retry
        )
        recoveryAction = when (kind) {
            VoiceFailureKind.PERMISSION -> start
            else -> null
        }
        retryVoiceButton.visibility = if (canRetry) View.VISIBLE else View.GONE
        copyDraftButton.visibility =
            if (canCopy && transcript.text.isNotBlank()) View.VISIBLE else View.GONE
        if (retryVoiceButton.visibility == View.GONE && copyDraftButton.visibility == View.GONE) {
            hideVoiceRecovery()
            return
        }
        if (voiceRecovery.visibility != View.VISIBLE) voiceRecovery.visibility = View.VISIBLE
        setVoiceRecoveryHeight(expanded = true)
    }

    fun hideVoiceRecovery() {
        if (!::controls.isInitialized) return
        voiceRecovery.visibility = View.GONE
        setVoiceRecoveryHeight(expanded = false)
    }

    private fun setVoiceRecoveryHeight(expanded: Boolean) {
        if (!::statusScroll.isInitialized) return
        val target = dp(if (expanded) 126 else 76)
        if (statusViewportHeightPx == target) return
        statusViewportHeightPx = target
        (statusScroll.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.height = target
            statusScroll.layoutParams = it
        }
        statusScroll.requestLayout()
        statusScroll.post { if (current()) windows.onAdditionalHeightChanged?.invoke() }
    }

    private fun refreshTranscriptFallback() {
        if (dismissChoices != null || !current() || !preeditState.isEmpty || !::candidateRow.isInitialized) return
        // A borrowed candidate view only owns the row while the user is composing.
        setCandidateHostVisible(false)
        setCandidateRowVisible(live?.touched != true &&
            VoiceTranscriptRow.show(candidateRow, candidateScroll, transcript, dp(48)))
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        if (empty) {
            clearCandidates()
            refreshTranscriptFallback()
        } else if (::candidateRow.isInitialized && transcript.parent === candidateRow) {
            clearCandidates()
        }
    }

    override fun onCandidateUpdate(data: FcitxEvent.CandidateListEvent.Data) {
        if (inline || !current() || !::candidateRow.isInitialized) return
        if (borrowedCandidate != null) {
            if (preeditState.isEmpty) {
                refreshTranscriptFallback()
            } else {
                setCandidateRowVisible(false)
                setCandidateHostVisible(data.candidates.isNotEmpty())
            }
            return
        }
        val token = pinyinCandidates.update(preeditState.isEmpty, data.candidates)
        candidateRow.removeAllViews()
        setCandidateRowVisible(false)
        if (::candidateScroll.isInitialized) candidateScroll.scrollTo(0, 0)
        if (preeditState.isEmpty) {
            refreshTranscriptFallback()
            return
        }
        fallbackCandidates.load(token, data)
    }

    private val fallbackCandidates: VoiceCandidateRow by lazy {
        VoiceCandidateRow(
            service, { candidateRow }, preeditState, pinyinCandidates, insertionGuard,
            current, ::clearCandidates, ::setCandidateRowVisible, theme,
        ) { label, click -> controls.button(label, action = click) }
    }

    fun showChoices(source: String, suggestion: String, select: (String) -> Unit, confirm: () -> Unit) {
        val parent = statusScroll.parent as LinearLayout
        val panel = DictationChoices(materialContext, source, suggestion, select) { confirm() }
        theme.bind(panel) { row, palette ->
            row.colors(palette.keyTextColor, palette.accentKeyBackgroundColor,
                palette.accentKeyTextColor, palette.keyBackgroundColor)
        }
        popup.dismissAll()
        val oldHeight = statusViewportHeightPx
        statusScroll.visibility = View.GONE
        clearCandidates()
        statusViewportHeightPx = dp(if (inline) 148 else 106)
        parent.addView(panel, 0, LinearLayout.LayoutParams(-1, statusViewportHeightPx))
        dismissChoices = {
            dismissChoices = null
            panel.dismiss()
            parent.removeView(panel)
            statusScroll.visibility = View.VISIBLE
            statusViewportHeightPx = oldHeight
            if (inline) windows.onAdditionalHeightChanged?.invoke()
        }
        select(suggestion)
        if (inline) windows.onAdditionalHeightChanged?.invoke()
    }

    override fun onImeUpdate(ime:InputMethodEntry) { if(::keyboard.isInitialized)keyboard.inputMethod(ime) }
    override fun onPunctuationUpdate(mapping:Map<String,String>) { if(::keyboard.isInitialized)keyboard.punctuation(mapping) }
    override fun onReturnKeyDrawableUpdate(resourceId:Int) { if(::keyboard.isInitialized)keyboard.returnDrawable(resourceId) }

    fun observeFrame(request: VoiceStartupTiming.Request) {
        if (panelDrawn && panelVisible(statusScroll)) {
            request.visible(VoiceStartupTiming.Frame.ALREADY_VISIBLE)
        } else awaitPanelFrame(request)
    }

    private fun panelVisible(panel: View) = panel.isShown && panel.windowVisibility == View.VISIBLE &&
        panel.alpha > 0f && panel.getGlobalVisibleRect(android.graphics.Rect())

    // A view can be attached before the voice row has been laid out. Wait for a visible frame,
    // keeping the software/older-Android fallback distinct from an actual frame commit.
    private fun awaitPanelFrame(request: VoiceStartupTiming.Request) {
        statusScroll.doOnPreDraw { panel ->
            if (!request.current || !current()) return@doOnPreDraw
            if (!panelVisible(panel)) {
                awaitPanelFrame(request)
                return@doOnPreDraw
            }
            val observer = panel.viewTreeObserver
            val commit = android.os.Build.VERSION.SDK_INT >= 29 && panel.isHardwareAccelerated && observer.isAlive
            val ready = Runnable {
                if (!request.current || !current()) return@Runnable
                if (!panelVisible(panel)) {
                    if (panel.isAttachedToWindow) awaitPanelFrame(request)
                    return@Runnable
                }
                panelDrawn = true
                request.visible(if (commit) VoiceStartupTiming.Frame.COMMITTED else VoiceStartupTiming.Frame.DRAWN)
            }
            if (android.os.Build.VERSION.SDK_INT >= 29 && commit) observer.registerFrameCommitCallback(ready)
            else panel.post(ready)
        }
    }

    fun attachKeyboard() {
        if (!inline) {
            keyboard.punctuation(punctuation.snapshot())
            keyboard.attach(fcitx.runImmediately { inputMethodEntryCached },returnKey.resourceId)
            takeCandidateBar()
            // Entering voice does not reset an existing Pinyin preedit. Replay its real
            // candidates as well, rather than waiting for the user to type another key.
            service.postFcitxJob {
                if (current() && (clientPreeditCached.isNotEmpty() || inputPanelCached.preedit.isNotEmpty())) {
                    val values = getCandidates(0, 48)
                    withContext(Dispatchers.Main.immediate) {
                        if (current()) onCandidateUpdate(FcitxEvent.CandidateListEvent.Data(candidates = values))
                    }
                }
            }
        }
    }

    fun releaseKeyboard() {
        if (::keyboard.isInitialized) keyboard.release()
    }

    fun resetKeyboard() {
        if (::keyboard.isInitialized) {
            keyboard.animate().cancel(); keyboard.translationX = 0f; keyboard.translationY = 0f
        }
    }

    private fun rockTyping() {
        if (!::keyboard.isInitialized || !keyboard.isShown ||
            org.fcitx.fcitx5.android.data.prefs.AppPrefs.getInstance().advanced.disableAnimation.getValue() ||
            org.fcitx.fcitx5.android.data.theme.ThemeManager.powerSaveMode ||
            (android.os.Build.VERSION.SDK_INT >= 26 && !android.animation.ValueAnimator.areAnimatorsEnabled())) return
        keyboard.animate().cancel()
        val direction = kotlin.random.Random.nextInt(-1, 2)
        keyboard.animate().translationX((direction * dp(5)).toFloat()).translationY(-dp(6).toFloat())
            .setDuration(55).withEndAction {
                if (active()) keyboard.animate().translationX(0f).translationY(0f).setDuration(75).start()
            }.start()
    }
}
