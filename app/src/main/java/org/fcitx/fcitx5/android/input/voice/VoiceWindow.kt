/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.theme.GlassSurface
import org.fcitx.fcitx5.android.data.theme.ToolPhase

import org.fcitx.fcitx5.android.data.clipboard.ClipboardGuard
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.InputToolPreferences
import android.Manifest
import android.content.res.ColorStateList
import android.content.Intent
import android.content.pm.PackageManager
import android.text.TextUtils
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.HorizontalScrollView
import android.widget.TextView
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.keyboard.EmbeddedKeyboardSurface
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import android.widget.FrameLayout
import org.fcitx.fcitx5.android.input.dependency.fcitx
import com.google.android.material.button.MaterialButton
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.data.theme.CharacterCoordinator
import org.fcitx.fcitx5.android.data.theme.CharacterScenePolicy
import org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.core.runtime.ModelResidency
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.data.theme.bind
import timber.log.Timber
import org.fcitx.fcitx5.android.data.theme.themeText
import org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow
import org.fcitx.fcitx5.android.ui.common.materialThemedContext
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.mechdancer.dependency.manager.must
import com.k2fsa.sherpa.onnx.OfflineRecognizer

/** Offline voice session; recording and models are disposed independently of Fcitx. */
class VoiceWindow(language: String, private var requestedAt: Long = 0L, private val inline: Boolean = false) : InputWindow.ExtendedInputWindow<VoiceWindow>(), InputBroadcastReceiver {
    // 方言模式已取消：机器上残留的 wu/mixed 偏好统一回落到中文，避免加载不存在的模型。
    private val language: String = VoiceLanguagePolicy.effectiveLanguage(language)
    private val service by manager.inputMethodService()

    /** Bundled Silero VAD for auto-endpointing; built on the recorder worker thread. */
    private fun voiceVadFactory(): (() -> VoiceVad?)? =
        if (!VoiceEngineReport.usesArmTranslation() && VoiceVadSettings.enabled(service)) ({ VoiceVad(service) }) else null
    private val theme by manager.theme()
    private val materialContext by lazy { materialThemedContext(context, theme) }
    private val modes: InputModeController by manager.must()
    private val fcitx by manager.fcitx()
    private val actions: CommonKeyActionListener by manager.must()
    private val popup: PopupComponent by manager.must()
    private val windows: InputWindowManager by manager.must()
    private val returnKey: ReturnKeyDrawableComponent by manager.must()
    private lateinit var keyboard: EmbeddedKeyboardSurface
    private val autoStart = VoiceAutoStart()
    private val insertionGuard = VoiceInsertGuard()
    private val pinyinCandidates = VoicePinyinCandidates()
    private val preeditState: PreeditEmptyStateComponent by manager.must()
    private val bar: KawaiiBarComponent by manager.must()
    private lateinit var candidateRow: LinearLayout
    private lateinit var candidateScroll: HorizontalScrollView
    private lateinit var candidateHost: FrameLayout
    private var borrowedCandidate: View? = null
    private lateinit var statusScroll: ScrollView
    private var statusViewportHeightPx = 0
    private val punctuation: org.fcitx.fcitx5.android.input.broadcast.PunctuationComponent by manager.must()
    override val additionalHeightPx: Int
        get() = statusViewportHeightPx + when {
            ::candidateHost.isInitialized && candidateHost.visibility == View.VISIBLE -> dp(48)
            ::candidateScroll.isInitialized && candidateScroll.visibility == View.VISIBLE -> dp(48)
            else -> 0
        }
    private val recordingLimit = Runnable { if(current() && recording) stop() }
    /**
     * Safety net for a dropped final callback or a stalled native finalization. Without it the
     * window can stay on "converting" forever with no way to leave the state.
     */
    private val finalizeWatchdog = Runnable {
        if (!active || !recording) return@Runnable
        runCatching {
            if (::status.isInitialized) status.text = context.getString(R.string.i18n_input_voice_recognition_timeout)
            reportDroppedFrames()
            closeRecording()
            showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank())
        }.onFailure { recordVoiceFailure("watchdog", it) }
    }
    override val useTransitions = false
    override val hideOrdinaryBar = true
    override val title: String = ""
    override val showTitle = false
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var recordButton: MaterialButton
    private var uncorrectedDraft: String? = null
    private var termJob: Job? = null
    private var reviewJob: Job? = null
    private var active = false
    private var toolRevision=0L
    private val toolHandler=android.os.Handler(android.os.Looper.getMainLooper())
    private val toolListener=android.content.SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        val chosen=language
        if(key==InputToolPreferences.voiceTool(chosen).key && !toolEnabled()) toolHandler.post {
            if(active && language==chosen) { dispose();exitVoice() }
        }
    }
    private fun toolEnabled()=InputToolPreferences.enabled(context,InputToolPreferences.voiceTool(language))
    private fun toolCurrent()=toolEnabled() && toolRevision==InputToolPreferences.revision(context,InputToolPreferences.voiceTool(language))
    private val dictation = VoiceDictationSession()
    private val generation get() = dictation.generation
    private var modelGeneration = 0L
    private var punctuationToken: Any? = null
    private var modelPreparationJob: Job? = null
    private var vocabularyJob: Job? = null
    private var pendingDecoder: PendingVoiceDecoder? = null
    private var panelDrawn = false
    private val startup = VoiceStartupTiming(android.os.SystemClock::elapsedRealtime) { event ->
        Timber.i("voice startup request=%d stage=%s ms=%d model=%s frame=%s",
            event.id, event.stage, event.ms, event.model ?: "-", event.frame ?: "-")
    }
    private var model: OfflineRecognizer? = null
    private var warmToken: Long? = null
    private var residency: ModelResidency.Lease? = null
    private var speech: OfflineRecorder? = null
    private var live: org.fcitx.fcitx5.android.input.LiveEditorOutput? = null
    private var finalizing = false

    private fun releaseOutput() {
        reviewJob?.cancel()
        reviewJob = null
        dismissChoices?.invoke()
        live?.let {
            service.releaseVoiceOutput(it)
            it.rollback()
        }
        live = null
        finalizing = false
    }

    private var recording = false
    private var characterOwner = 0L
    private var companionArt: org.fcitx.fcitx5.android.data.theme.MascotArtworkView? = null
    private var completed by dictation::completed
    private var loading = false
    private var connection: InputConnection? = null
    private var inputSession = -1L
    private var captureRevision = -1L
    private var renderPartial: Runnable? = null
    private var hotwords: List<String> = emptyList()
    private var modelRefreshPending = false
    private val modelInstallListener = VoiceModelInstallListener { onVoiceModelInstalled() }
    private lateinit var waveform: VoiceWaveformView
    private lateinit var duration: TextView
    private lateinit var levelLabel: TextView
    private lateinit var voiceRecovery: LinearLayout
    private lateinit var retryVoiceButton: MaterialButton
    private lateinit var copyDraftButton: MaterialButton
    private var recoveryAction: (() -> Unit)? = null
    private var lastLevelUpdateAt = 0L
    private var reportedDroppedFrames = 0
    private var recordingStartedAt = 0L
    private val durationTicker = object : Runnable {
        override fun run() {
            if (!recording || !::duration.isInitialized) return
            if (!current()) {
                closeRecording(discardDraft = true)
                return
            }
            if (!keepCapturePermission()) return
            val elapsed = (android.os.SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0L)
            val seconds = elapsed / 1000
            duration.text = String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
            duration.postDelayed(this, 1000L - elapsed % 1000L)
        }
    }
    // Preserve the decoder text for punctuation and term matching. The displayed
    // transcript is also the source for the live editor preview and final insertion.
    private fun displayTranscript(raw: String) =
        if (VoiceLanguagePolicy.supportsChineseTerms(language)) NineKeyScript.output(context, raw) else raw

    private fun showPartial(raw: String) {
        val display = displayTranscript(raw)
        // Updating an identical string would also rewrite the host's composing span.
        val text = transcript.text
        if (android.text.TextUtils.equals(text, display)) return
        if (text is android.text.Editable) {
            val start = VoiceDictationSession.stablePrefix(text, display)
            text.replace(start, text.length, display, start, display.length)
        } else transcript.setText(display, TextView.BufferType.EDITABLE)
    }

    companion object {
        private const val ModelPreparationTimeoutMs = 90_000L
        // G107: the numeric level label updates at most 15 times per second (>=66ms apart).
        private const val LevelLabelIntervalMs = 66L
    }

    private fun clearPendingPartial() {
        renderPartial?.let { if (::transcript.isInitialized) transcript.removeCallbacks(it) }
        dictation.pendingPartial = null
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private fun button(label: String, prominent: Boolean = false, action: () -> Unit) = MaterialButton(materialContext).apply {
        text = label; isAllCaps = false; textSize = 14f
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48)
        setPadding(dp(8), 0, dp(8), 0)
        theme.bind(this) { view, palette ->
            val fill = if (prominent) palette.accentKeyBackgroundColor else palette.altKeyBackgroundColor
            val glass = org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive
            view.backgroundTintList = ColorStateList.valueOf(if (glass)
                androidx.core.graphics.ColorUtils.setAlphaComponent(fill, if (prominent) 220 else 155) else fill)
            view.strokeWidth = if (glass) dp(1) else 0
            if (glass) view.strokeColor = ColorStateList.valueOf(0x68ffffff)
            view.setTextColor(if (prominent) palette.accentKeyTextColor else palette.altKeyTextColor)
            view.rippleColor = ColorStateList.valueOf(palette.keyPressHighlightColor)
        }
        setOnClickListener {
            org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(it)
            action()
        }
    }

    override fun onCreateView(): View {
        statusViewportHeightPx = dp(76)
        status = VoiceStatusLine.create(materialContext).apply {
            text = context.getString(R.string.i18n_input_voice_preparing)
            maxLines = 2
            textSize = 13f
            includeFontPadding = false
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { if (current()) showTranscriptOptions(this) }
            themeText(theme) { if (inline || org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive) it.keyTextColor else it.candidateCommentColor }
        }
        waveform = VoiceWaveformView(materialContext).apply {
            theme.bind(this) { view, palette -> view.barColor = if (inline || org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive) palette.keyTextColor else palette.candidateTextColor }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        duration = TextView(materialContext).apply {
            text = "00:00"
            textSize = 11f
            gravity = android.view.Gravity.CENTER
            themeText(theme) { if (inline || org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive) it.keyTextColor else it.candidateCommentColor }
        }
        // Numeric level readout next to the waveform: the wave conveys motion, this line
        // answers "is the mic actually picking me up" at a glance and for screen readers.
        levelLabel = TextView(materialContext).apply {
            text = context.getString(R.string.i18n_input_voice_level, "0")
            textSize = 11f
            gravity = android.view.Gravity.CENTER
            maxLines = 1
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 8, 11, 1, android.util.TypedValue.COMPLEX_UNIT_SP
            )
            visibility = View.INVISIBLE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            themeText(theme) { if (inline || org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive) it.keyTextColor else it.candidateCommentColor }
        }
        transcript = TextView(materialContext).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setTextIsSelectable(true)
            contentDescription = context.getString(R.string.i18n_input_voice_preview_desc)
            themeText(theme) { it.keyTextColor }
            CandidateTypography.apply(this)
            setOnClickListener { if (current()) showTranscriptOptions(this) }
            setOnLongClickListener { if (current()) showTranscriptOptions(this); true }
        }
        recordButton = button(context.getString(R.string.i18n_input_voice_record), prominent = true) {
            onRecordClick()
        }
            .apply { contentDescription = context.getString(R.string.i18n_input_voice_record_desc) }
        val panel = LinearLayout(materialContext).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(2), dp(8), dp(2))
            addView(LinearLayout(materialContext).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(org.fcitx.fcitx5.android.data.theme.MascotArtworkView(materialContext).apply {
                    pose = org.fcitx.fcitx5.android.data.theme.MascotArtworkView.Pose.Headphones; hideWhenOriginal = true
                    companionArt = this
                    requiresInputSession = true
                    showPhase(ToolPhase.LISTEN_READY)
                    setOnClickListener { reactToTap() }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(status, LinearLayout.LayoutParams(0, dp(48), 1f))
                fun compact(view: MaterialButton, width: Int, gap: Int) {
                    view.setSingleLine()
                    view.insetTop = dp(8)
                    view.insetBottom = dp(8)
                    view.cornerRadius = dp(16)
                    view.setPadding(dp(2), 0, dp(2), 0)
                    androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                        view, 9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    addView(view, LinearLayout.LayoutParams(dp(width), dp(48)).apply { marginStart = dp(gap) })
                }
                compact(recordButton, 48, 4)
                compact(button(context.getString(R.string.i18n_input_voice_cancel)) { cancelDictation() }.apply {
                    contentDescription = context.getString(R.string.i18n_input_voice_cancel_desc)
                }, 48, 6)
            })
            addView(LinearLayout(materialContext).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(waveform, LinearLayout.LayoutParams(0, dp(22), 1f))
                addView(duration, LinearLayout.LayoutParams(dp(52), dp(22)))
                addView(levelLabel, LinearLayout.LayoutParams(dp(76), dp(22)).apply {
                    marginStart = dp(4)
                })
            })
            // Recovery actions stay hidden during normal dictation and only appear after a
            // failure/timeout. Keeping them off the main row avoids accidental taps while talking.
            voiceRecovery = LinearLayout(materialContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                visibility = View.GONE
                retryVoiceButton = button(context.getString(R.string.i18n_input_voice_retry), prominent = true) {
                    (recoveryAction ?: ::retryVoice)()
                }
                copyDraftButton = button(context.getString(R.string.i18n_input_voice_copy_draft)) { copyVoiceDraft() }
                addView(retryVoiceButton, LinearLayout.LayoutParams(0, dp(48), 1f))
                addView(copyDraftButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    marginStart = dp(8)
                })
            }
            addView(voiceRecovery, LinearLayout.LayoutParams(-1, dp(48)))
        }
        if (!inline) keyboard = EmbeddedKeyboardSurface(context, theme,
            KeyActionListener { action, source ->
                if(current() && !insertionGuard.busy()) {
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
                    if (recording && !finalizing && !s.isNullOrBlank()) live?.preview(s.toString())
                    refreshTranscriptFallback()
                }
            }
        })
        statusScroll = ScrollView(materialContext).apply { addView(panel) }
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

    private fun clearCandidates() {
        pinyinCandidates.clear()
        if (::candidateRow.isInitialized) candidateRow.removeAllViews()
        setCandidateRowVisible(false)
    }

    private fun setCandidateRowVisible(visible: Boolean) {
        if (!::candidateScroll.isInitialized) return
        val target = if (visible) View.VISIBLE else View.GONE
        if (candidateScroll.visibility == target) return
        candidateScroll.visibility = target
        candidateScroll.post {
            if (current()) windows.onAdditionalHeightChanged?.invoke()
        }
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

    private fun releaseCandidateBar() {
        if (borrowedCandidate == null) return
        candidateHost.removeAllViews()
        borrowedCandidate = null
        bar.releaseCandidateView()
        candidateHost.visibility = View.GONE
    }

    private fun setCandidateHostVisible(visible: Boolean) {
        if (!::candidateHost.isInitialized) return
        val target = if (visible) View.VISIBLE else View.GONE
        if (candidateHost.visibility == target) return
        candidateHost.visibility = target
        candidateHost.post { if (current()) windows.onAdditionalHeightChanged?.invoke() }
    }

    private fun showVoiceRecovery(
        canRetry: Boolean = true,
        canCopy: Boolean = true,
        kind: VoiceFailureKind? = null,
    ) {
        if (!::voiceRecovery.isInitialized) return
        companionArt?.showPhase(ToolPhase.ERROR)
        retryVoiceButton.text = context.getString(
            if (kind != null) VoiceFailurePlan.actionRes(kind) else R.string.i18n_input_voice_retry
        )
        recoveryAction = when (kind) {
            VoiceFailureKind.PERMISSION -> ({ start() })
            VoiceFailureKind.MODEL_MISSING -> (::retryVoice)
            VoiceFailureKind.ENGINE -> (::retryVoice)
            null -> null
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

    private fun hideVoiceRecovery() {
        if (!::voiceRecovery.isInitialized) return
        voiceRecovery.visibility = View.GONE
        setVoiceRecoveryHeight(expanded = false)
    }

    /** Clears the live level readout; called whenever capture stops or the panel resets. */
    private fun resetLevelLabel() {
        lastLevelUpdateAt = 0L
        if (!::levelLabel.isInitialized) return
        levelLabel.text = context.getString(R.string.i18n_input_voice_level, "0")
        levelLabel.visibility = View.INVISIBLE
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

    private fun retryVoice() {
        if (!current() || loading || recording) return
        hideVoiceRecovery()
        if (VoiceModelPlan.ready(language, model != null)) {
            start()
        } else {
            prepareForRecording()
        }
    }

    private fun copyVoiceDraft() {
        val text = transcript.text?.toString().orEmpty()
        if (text.isBlank()) return
        runCatching {
            ClipboardGuard.setPrimaryClip(
                context,
                android.content.ClipData.newPlainText(
                    context.getString(R.string.i18n_input_voice_draft_clip), text
                )
            )
        }
        status.text = context.getString(R.string.i18n_input_voice_draft_copied)
    }

    /**
     * Records the real throwable (class, message, stack) in the local diagnostics log instead of
     * leaving the user with only a transient status line; the toast/status stays as the visible
     * hint, the log carries the stage that failed.
     */
    private fun recordVoiceFailure(stage: String, error: Throwable) {
        Timber.w(error, "voice window %s failed: %s", stage, error.javaClass.name)
    }

    /** Reports decoder backlog once per recording without changing recognition output. */
    private fun reportDroppedFrames() {
        val dropped = speech?.droppedFrames ?: 0
        if (dropped <= reportedDroppedFrames) return
        reportedDroppedFrames = dropped
        val message = "voice packet queue dropped $dropped oldest packet(s)"
        android.util.Log.w("VoiceWindow", message)
    }

    private fun refreshTranscriptFallback() {
        if (!current() || !preeditState.isEmpty || !::candidateRow.isInitialized) return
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
            ::current, ::clearCandidates, ::setCandidateRowVisible, theme,
        ) { label, click -> button(label, action = click) }
    }

    private fun showTranscriptOptions(anchor:View) {
        org.fcitx.fcitx5.android.ui.common.glassPopup(materialContext,anchor).apply {
            menu.add(context.getString(R.string.i18n_input_voice_clear_draft))
            if (!recording && transcript.text.isNotBlank()) {
                menu.add(context.getString(R.string.i18n_input_voice_copy_draft)); menu.add(context.getString(R.string.i18n_input_voice_insert_draft))
                if (uncorrectedDraft != null) menu.add(context.getString(R.string.i18n_input_voice_restore_recognition))
            }
            setOnMenuItemClickListener { item ->
                if(current()) {
                    when(item.title.toString()) {
                        context.getString(R.string.i18n_input_voice_copy_draft) -> { ClipboardGuard.setPrimaryClip(context, android.content.ClipData.newPlainText(context.getString(R.string.i18n_input_voice_draft_clip), transcript.text)); return@setOnMenuItemClickListener true }
                        context.getString(R.string.i18n_input_voice_insert_draft) -> { insertTranscript(); return@setOnMenuItemClickListener true }
                        context.getString(R.string.i18n_input_voice_restore_recognition) -> { uncorrectedDraft?.let { completed = it; transcript.text = displayTranscript(it) }; uncorrectedDraft=null; return@setOnMenuItemClickListener true }
                    }
                    if (item.title != context.getString(R.string.i18n_input_voice_clear_draft)) {
                        return@setOnMenuItemClickListener false
                    }
                    dispose()
                    completed = ""
                    uncorrectedDraft = null
                    transcript.text = ""
                    toolRevision = InputToolPreferences.revision(context, InputToolPreferences.voiceTool(language))
                    prepareModel()
                };true
            }; show()
        }
    }

    /**
     * Restore only a verified live span. A moved cursor invalidates ownership.
     */
    private fun exitVoice() {
        if (inline) windows.closeInkVoice(this) else modes.returnToMode()
    }

    private fun cancelDictation() {
        if (!active) return
        if (::status.isInitialized) status.text = context.getString(R.string.i18n_input_voice_cancelled)
        dispose()
        exitVoice()
    }

    private var dismissChoices: (() -> Unit)? = null

    /** On tight devices, only model inference must wait for recorder teardown.
     * Splitting, terminology lookup and the bilingual grammar need no second model. */
    private fun releaseForTranslation(): Deferred<Unit>? {
        val used = model
        if (used == null || !VoiceMemoryGuard.conserve(VoiceMemoryGuard.headroom(service))) return null
        val released = CompletableDeferred<Unit>()
        val recorder = speech
        val owner = punctuationToken
        model = null
        warmToken = null
        speech = null
        punctuationToken = null
        fun release() = Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable {
            runCatching { used.release() }
            if (owner != null) runCatching { VoicePunctuation.release(owner) }
            released.complete(Unit)
        })
        if (recorder == null) release() else recorder.shutdown(::release)
        return released
    }

    private fun reviewOrInsert(original: String, revised: String, prefix: String) {
        val source = displayTranscript(original)
        val suggestion = displayTranscript(revised)
        if (!SpeechEditor.needsChoice(source, suggestion)) {
            insertTranscript()
            return
        }
        val token = generation
        val parent = statusScroll.parent as LinearLayout
        val previous = (0 until parent.childCount).map { parent.getChildAt(it) to parent.getChildAt(it).visibility }
        var roundTrip: String? = null
        var started = android.os.SystemClock.elapsedRealtime()
        var previewed = false
        fun stage(name: String) {
            Timber.i("voice roundtrip stage=%s ms=%d", name, android.os.SystemClock.elapsedRealtime() - started)
        }
        val panel = DictationChoices(materialContext, source, suggestion) { selected ->
            if (token != generation || !current() || recording || !finalizing) return@DictationChoices
            if (!keepCapturePermission()) return@DictationChoices
            stage("selected")
            dismissChoices?.invoke()
            if (token == generation && current() && !recording && finalizing) {
                completed = when (selected) {
                    source -> original
                    suggestion -> revised
                    else -> roundTrip ?: return@DictationChoices
                }
                transcript.text = selected
                insertTranscript()
            }
        }
        theme.bind(panel) { row, palette ->
            row.colors(palette.keyTextColor, palette.accentKeyBackgroundColor,
                palette.accentKeyTextColor, palette.keyBackgroundColor)
        }
        popup.dismissAll()
        previous.forEach { it.first.visibility = View.GONE }
        val oldHeight = statusViewportHeightPx
        if (inline) statusViewportHeightPx = dp(212)
        parent.addView(panel, LinearLayout.LayoutParams(-1, if (inline) statusViewportHeightPx else -1))
        val tail = revised.removePrefix(prefix)
        val translator = if (VoiceLanguagePolicy.supportsChineseTerms(language) &&
            tail.any { it in '一'..'鿿' }) DictationRoundTrip(context.applicationContext) else null
        dismissChoices = {
            dismissChoices = null
            panel.dismiss()
            translator?.close()
            parent.removeView(panel)
            previous.forEach { it.first.visibility = it.second }
            statusViewportHeightPx = oldHeight
            if (inline) windows.onAdditionalHeightChanged?.invoke()
        }
        translator?.let { client ->
            fun visible() = token == generation && current() && finalizing && panel.parent === parent &&
                keepCapturePermission()
            fun translate() {
                client.start(tail, preview = { partial ->
                    if (visible()) {
                        panel.preview(displayTranscript(prefix + partial))
                        if (!previewed) {
                            previewed = true
                            stage("preview")
                        }
                    }
                }) { value ->
                    if (visible()) {
                        // A failed optional retry cannot erase the complete result
                        // the user was already comparing. Preserve its review label.
                        if (value != null) roundTrip = prefix + value
                        val shown = roundTrip?.removePrefix(prefix)
                        if (shown != null && SpokenChinese.needsReview(tail, shown)) {
                            panel.review(tail, shown, previous = value == null,
                                allowRetry = !client.preferPlain || value == null)
                        }
                        panel.finish(roundTrip?.let(::displayTranscript))
                        stage(when {
                            client.timedOut -> "timeout"
                            value == null -> "failure"
                            value == tail -> "unchanged"
                            else -> "ready"
                        })
                    }
                }
            }
            panel.retry = {
                if (visible()) {
                    started = android.os.SystemClock.elapsedRealtime()
                    previewed = false
                    if (roundTrip != null) client.preferPlain = true
                    panel.pending()
                    translate()
                }
            }
            panel.pending()
            client.voiceRelease = releaseForTranslation()
            if (visible()) translate()
        }
        if (inline) windows.onAdditionalHeightChanged?.invoke()
    }

    private fun insertTranscript() {
        if(recording) { status.text=context.getString(R.string.i18n_input_voice_stop_before_confirm);return }
        if(!current() || transcript.text.isBlank())return
        val ticket=insertionGuard.begin(); if(ticket==0L)return
        popup.dismissAll()
        val text=transcript.text.toString();val token=generation
        service.lifecycleScope.launch {
            try {
                OrderedInput.await<org.fcitx.fcitx5.android.core.FcitxAPI,Unit>(service::postFcitxJob) {
                    if(!current() || token!=generation || recording)return@await
                    // Do not guess which candidate the user intended or discard a remaining segment.
                    if(inputMethodEntryCached.languageCode.startsWith("zh") &&
                        (clientPreeditCached.isNotEmpty() || inputPanelCached.preedit.isNotEmpty()))
                        throw IllegalStateException(context.getString(R.string.i18n_input_voice_draft_kept))
                    service.finishComposing()
                    reset()
                    // Keep validation and commit inside the same serial engine operation.
                    // A queued hardware key must not begin a new preedit between them.
                    withContext(Dispatchers.Main.immediate) {
                        // The last partial can still be waiting for the editor's span callback.
                        for (attempt in 1..8) {
                            if (live?.waiting != true || live?.interrupted == true) break
                            kotlinx.coroutines.delay(16)
                        }
                        // The editor may have changed or the mic permission may have been
                        // revoked during the queued engine job or the composing-span wait.
                        if (token != generation || !current() || (finalizing && !keepCapturePermission()))
                            return@withContext
                        if (dictation.commit(token, current(), recording, text) { final ->
                                val output = live
                                if (output != null) {
                                    check(output.finish(final)) { context.getString(R.string.i18n_input_voice_draft_kept) }
                                } else {
                                    check(captureRevision == service.directEditGeneration) {
                                        context.getString(R.string.hy_change)
                                    }
                                    service.commitText(final)
                                }
                                releaseOutput()
                            }) {
                            companionArt?.showPhase(ToolPhase.READY)
                            transcript.text = ""
                        }
                    }
                }
                if (current() && token == generation && !recording && transcript.text.isBlank()) {
                    exitVoice()
                }
            } catch(e:kotlinx.coroutines.TimeoutCancellationException) {
                if(current() && token == generation) {
                    status.text=context.getString(R.string.i18n_input_voice_engine_busy)
                    showVoiceRecovery(canRetry = false, canCopy = transcript.text.isNotBlank())
                }
            }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                if(current() && token==generation) {
                    status.text=e.message ?: context.getString(R.string.i18n_input_voice_insert_failed)
                    showVoiceRecovery(canRetry = false, canCopy = transcript.text.isNotBlank())
                }
            }
            finally { insertionGuard.complete(ticket) }
        }
    }

    override fun onImeUpdate(ime:InputMethodEntry) { if(::keyboard.isInitialized)keyboard.inputMethod(ime) }
    override fun onPunctuationUpdate(mapping:Map<String,String>) { if(::keyboard.isInitialized)keyboard.punctuation(mapping) }
    override fun onReturnKeyDrawableUpdate(resourceId:Int) { if(::keyboard.isInitialized)keyboard.returnDrawable(resourceId) }


    private fun normalizeTerms() {
        termJob?.cancel()
        if (!current() || recording || !VoiceLanguagePolicy.supportsChineseTerms(language)) return
        val original = completed
        if (original.isBlank() || transcript.text.toString() != original) return
        val token = generation
        termJob = service.lifecycleScope.launch {
            val terms = try {
                withContext(Dispatchers.IO) { VoiceTermCorrection.apply(service, original) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            if (terms.substitutions == 0 || VoiceMeaning.safe(original, terms.text) == original) return@launch
            if (!current() || recording || token != generation || completed != original ||
                transcript.text.toString() != original) return@launch
            uncorrectedDraft = original
            completed = terms.text
            transcript.text = displayTranscript(completed)
            status.text = context.getString(R.string.i18n_input_voice_terms_applied, terms.substitutions)
        }
    }

    private fun current() = active && inputSession == service.inputSessionId &&
        connection != null && connection === service.currentInputConnection && toolCurrent() &&
        !HandwritingWindow.isPassword(service.currentInputEditorInfo)

    /** Recognition feedback is not confirmation that an editor accepted the text. */
    private fun characterRecognitionResult(token: Long, recognized: Boolean) {
        if (!current() || token != generation) return
        companionArt?.showPhase(if (recognized) ToolPhase.TRANSCRIBING else ToolPhase.REVIEW)
        SharedCharacterScenes.feedback(characterOwner,
            if (recognized) CharacterCoordinator.Feedback.WAVE else CharacterCoordinator.Feedback.BLINK,
            false)
    }

    private fun onVoiceModelInstalled() {
        service.lifecycleScope.launch(Dispatchers.Main) {
            if (!active) return@launch
            if (recording) {
                modelRefreshPending = true
                return@launch
            }
            if (!loading) prepareModel()
        }
    }

    private fun beginStartup(): VoiceStartupTiming.Request {
        val request = startup.begin(requestedAt)
        requestedAt = 0L
        if (panelDrawn && panelVisible(statusScroll)) {
            request.visible(VoiceStartupTiming.Frame.ALREADY_VISIBLE)
        } else awaitPanelFrame(request)
        return request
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

    private fun prepareForRecording(request: VoiceStartupTiming.Request = beginStartup()) {
        autoStart.request(service.inputSessionId, service.currentInputConnection)
        prepareModel(request)
    }

    // Background refreshes (e.g. a newly installed model) have no explicit recording request.
    private fun prepareModel(request: VoiceStartupTiming.Request? = null) {
        // Repeated opening of the panel can schedule more than one prepare; the first job wins and
        // every extra call is a no-op instead of building a second recognizer.
        if(!toolCurrent() || loading) return
        hideVoiceRecovery()
        val token = ++modelGeneration
        loading = true
        companionArt?.showPhase(ToolPhase.PREPARING)
        status.text = context.getString(R.string.i18n_input_voice_preparing_model)
        recordButton.isEnabled = false
        val chosenLanguage = language
        // Cancel an older attempt before the pre-flight, so a stale job cannot overwrite the
        // status the pre-flight is about to show.
        modelPreparationJob?.cancel()
        if (VoiceEngineReport.usesArmTranslation()) {
            loading = false
            recordButton.isEnabled = false
            status.text = context.getString(R.string.i18n_input_voice_asr_incompatible)
            showVoiceRecovery(canRetry = false, canCopy = transcript.text.isNotBlank(), kind = VoiceFailureKind.ENGINE)
            return
        }
        val pending = if (hasRecordPermission() && current() &&
            autoStart.consume(service.inputSessionId, service.currentInputConnection)) {
            PendingVoiceDecoder().also { start(it, request) }
        } else null
        vocabularyJob?.cancel()
        hotwords = VoiceMeaning.hotwords(emptyList())
        if (VoiceLanguagePolicy.supportsChineseTerms(chosenLanguage)) {
            vocabularyJob = service.lifecycleScope.launch {
                val terms = withContext(Dispatchers.IO) {
                    runCatching { SpeechEditor.prepare() }
                    runCatching { org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager.voiceVocabularyForCorrection() }
                        .getOrDefault(emptyList())
                }
                if (token == modelGeneration && current()) {
                    hotwords = VoiceMeaning.hotwords(terms)
                    withContext(Dispatchers.IO) { runCatching { VoiceTermCorrection.prepare(service, terms) } }
                }
            }
        }
        residency = ModelResidency.enter(ModelResidency.Kind.VOICE, WarmVoiceModel::trim)
        modelPreparationJob = service.lifecycleScope.launch {
            var loaded: OfflineRecognizer? = null
            var source = VoiceStartupTiming.Source.COLD
            var lease: Long? = null
            try {
                withTimeout(ModelPreparationTimeoutMs) {
                    withContext(Dispatchers.IO) {
                        val coroutine = currentCoroutineContext()
                        synchronized(WarmVoiceModel.preparationLock) {
                            coroutine.ensureActive()
                            val (ticket, cached) = WarmVoiceModel.claim()
                            // An explicit recording can use an already prepared recognizer even
                            // if power saving started mid-request. In that case never retain it.
                            if (AdaptiveInputPolicy.canPrewarm) lease = ticket
                            source = cached?.source ?: VoiceStartupTiming.Source.COLD
                            loaded = cached?.model ?: SherpaVoiceModels.createRecognizer(service, chosenLanguage)
                            coroutine.ensureActive()
                        }
                    }
                }
                if (token != modelGeneration || !current() || language != chosenLanguage) return@launch
                val previousModel = model
                model = loaded; loaded = null
                warmToken = lease
                if (previousModel != null) Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext,
                    Runnable { runCatching { previousModel.release() } })
                loading = false
                val decoder = pendingDecoder
                if (pending != null && pending === decoder) {
                    pendingDecoder = null
                    if (decoder.attach(QwenVoiceDecoder(requireNotNull(model)))) request?.modelReady(source)
                } else if (!recording) {
                    request?.modelReady(source)
                    recordButton.isEnabled = true
                    companionArt?.showPhase(ToolPhase.LISTEN_READY)
                    status.text = context.getString(R.string.i18n_input_voice_ready)
                }
                // Let ASR finish the memory-intensive cold start before optional punctuation.
                if (VoiceLanguagePolicy.supportsChineseTerms(chosenLanguage) &&
                    !AdaptiveInputPolicy.powerSave && VoiceQualityPreferences.neuralPunctuation(service) &&
                    VoiceMemoryGuard.mayPreload(service)
                ) {
                    val owner = VoicePunctuation.claim()
                    punctuationToken = owner
                    service.lifecycleScope.launch(Dispatchers.IO) {
                        runCatching { VoicePunctuation.prepare(service, owner) }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                if (token == modelGeneration && current()) {
                    loading = false; recordButton.isEnabled = true
                    status.text = context.getString(R.string.i18n_input_voice_model_timeout)
                    showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = VoiceFailureKind.ENGINE)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == modelGeneration && current()) {
                    loading = false; recordButton.isEnabled = true
                    recordVoiceFailure("prepare", e)
                    val kind = VoiceFailurePlan.kindOf(e)
                    status.text = if (kind == VoiceFailureKind.ENGINE) {
                        context.getString(R.string.i18n_input_voice_model_failed, e.message ?: "")
                    } else {
                        context.getString(VoiceFailurePlan.messageRes(kind))
                    }
                    showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = kind)
                }
            } catch (e: LinkageError) {
                if (token == modelGeneration && current()) {
                    loading = false; recordButton.isEnabled = true
                    recordVoiceFailure("prepare", e)
                    status.text = context.getString(
                        R.string.i18n_input_voice_engine_load_failed,
                        VoiceModelMessage.linkageErrorDetail(e)
                    )
                    showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = VoiceFailureKind.ENGINE)
                }
            } catch (e: Throwable) {
                // Errors (OOM on a large pack, native aborts surfaced as Error) must not kill the
                // process: the panel reports "model failed" and stays usable.
                if (token == modelGeneration && current()) {
                    loading = false; recordButton.isEnabled = true
                    recordVoiceFailure("prepare", e)
                    status.text = context.getString(
                        R.string.i18n_input_voice_model_failed,
                        e.message ?: e.javaClass.simpleName
                    )
                    showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = VoiceFailureKind.ENGINE)
                }
            } finally {
                if (pending != null && pendingDecoder === pending) {
                    closeRecording(discardDraft = true)
                    recordButton.removeCallbacks(finalizeWatchdog)
                }
                if (token == modelGeneration && loading) {
                    loading = false
                    if (::recordButton.isInitialized) recordButton.isEnabled = true
                }
                loaded?.let { unused ->
                    Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext,
                        Runnable { runCatching { unused.release() } })
                }
            }
        }
    }

    /**
     * Single entry point for the record button. [VoiceStartPolicy] keeps a double tap from asking
     * for a second native recorder while the first one is still being created.
     */
    private fun onRecordClick() {
        val action = VoiceStartPolicy.action(
            active = active && current(),
            recording = recording,
            loading = loading,
            permissionGranted = hasRecordPermission(),
            modelReady = VoiceModelPlan.ready(language, model != null),
            insertionBusy = insertionGuard.busy(),
        )
        when (action) {
            VoiceStartPolicy.Action.RECORD -> start()
            VoiceStartPolicy.Action.STOP -> stop()
            VoiceStartPolicy.Action.PREPARE_MODEL -> prepareForRecording()
            VoiceStartPolicy.Action.REQUEST_PERMISSION -> requestRecordPermission()
            VoiceStartPolicy.Action.IGNORE -> Unit
        }
    }

    private fun hasRecordPermission(): Boolean = runCatching {
        service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** Only called on the main thread after checking ownership of the current capture. */
    private fun keepCapturePermission(): Boolean {
        if (hasRecordPermission()) return true
        cancelDictation()
        return false
    }

    private fun requestRecordPermission() {
        if (!::status.isInitialized) return
        status.text = context.getString(VoiceFailurePlan.messageRes(VoiceFailureKind.PERMISSION))
        runCatching {
            showVoiceRecovery(canRetry = true, canCopy = false, kind = VoiceFailureKind.PERMISSION)
        }.onFailure { recordVoiceFailure("permission-ui", it) }
        runCatching {
            service.startActivity(
                Intent(service, MicrophonePermissionActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { recordVoiceFailure("permission-activity", it) }
    }

    private fun start(
        pending: PendingVoiceDecoder? = null, request: VoiceStartupTiming.Request? = null
    ) {
        if (!current() || recording || (loading && pending == null) || insertionGuard.busy()) return
        if (!hasRecordPermission()) {
            requestRecordPermission()
            return
        }
        val attempt = request ?: beginStartup()
        hideVoiceRecovery()
        reportedDroppedFrames = 0
        val ready = VoiceModelPlan.ready(language, model != null)
        if (!ready && pending == null) {
            prepareForRecording(attempt)
            return
        }
        if (pending == null) attempt.modelReady(VoiceStartupTiming.Source.REUSED)
        closeRecording(keepStartup = true)
        transcript.text = displayTranscript(completed)
        val draft = VoiceRecordingDraft(dictation, language)
        val token = draft.token
        fun valid() = current() && token == generation
        val levelListener: (Float) -> Unit = { level ->
            // G107: both live indicators are limited by their own >=66ms uptimeMillis gate;
            // pushLevel only calls invalidate when its gate opens, so this callback stays cheap
            // even when the recorder pushes a level every few milliseconds.
            if (valid() && recording && ::waveform.isInitialized) waveform.pushLevel(level)
            val now = android.os.SystemClock.uptimeMillis()
            if (valid() && recording && ::levelLabel.isInitialized && now - lastLevelUpdateAt >= LevelLabelIntervalMs) {
                lastLevelUpdateAt = now
                companionArt?.showListeningLevel(level)
                val percent = VoiceLevelPresentation.percent(level, java.util.Locale.getDefault())
                levelLabel.text = context.getString(R.string.i18n_input_voice_level, percent)
            }
        }
        try {
            service.beginVoiceCaptureForeground()
            val recorder = run {
                pendingDecoder = pending
                val decoder = pending ?: QwenVoiceDecoder(requireNotNull(model))
                OfflineRecorder(decoder, levelListener, voiceVadFactory()).also { speech = it }
            }
            val render = Runnable { draft.takePreview(current())?.let(::showPartial) }
            renderPartial = render
            val listener = object : VoiceRecognitionListener {
                private fun append(hypothesis: String) {
                    if (!valid()) return
                    try {
                        clearPendingPartial()
                        val changed = draft.append(hypothesis) { VoiceQualityPreferences.autoPunctuation(context) }
                        attempt.result(nonEmpty = changed)
                        transcript.text = displayTranscript(completed)
                    } catch (t: Throwable) {
                        recordVoiceFailure("result", t)
                    }
                }

                override fun onPartialResult(hypothesis: String?) {
                    if (!valid()) return
                    try {
                        val update = draft.preview(hypothesis)
                        if (update == VoiceRecordingDraft.Update.IGNORED) return
                        attempt.result(nonEmpty = true)
                        if (update == VoiceRecordingDraft.Update.SCHEDULE) {
                            transcript.postDelayed(render, AdaptiveInputPolicy.partialUpdateMs)
                        }
                    } catch (t: Throwable) {
                        recordVoiceFailure("partial", t)
                    }
                }
                override fun onResult(hypothesis: String?) = append(hypothesis.orEmpty())
                override fun onFinalResult(hypothesis: String?) {
                  try {
                    // Never gate the UI reset on `valid()`: an editor can replace its
                    // InputConnection mid-dictation, and dropping the callback that way used to
                    // leave the window stuck on "converting" forever.
                    if (token != generation) return
                    if (!keepCapturePermission()) return
                    var untouched = ""
                    var originalTail = ""
                    var editable = false
                    if (valid()) {
                        finalizing = true
                        append(hypothesis.orEmpty())
                        untouched = completed
                        draft.finish {
                            originalTail = it
                            editable = VoiceLanguagePolicy.supportsChineseTerms(language) &&
                                !VoiceRulePunctuator.hasSpokenCommands(it)
                            VoiceFinalText.punctuate(context, language, it, hotwords)
                        }
                        transcript.text = displayTranscript(completed)
                    }
                    reportDroppedFrames()
                    resetRecordUi()
                    hideVoiceRecovery()
                    if (!valid()) {
                        releaseOutput()
                        dictation.discard()
                        clearPendingPartial()
                        transcript.text = ""
                        if (active) {
                            status.text = context.getString(R.string.i18n_input_voice_recording_ended_short)
                            showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank())
                        }
                        return
                    }
                    val recognized = draft.hasNewSpeech()
                    characterRecognitionResult(token, recognized)
                    status.text = if (!recognized) context.getString(R.string.i18n_input_voice_no_speech)
                        else context.getString(R.string.i18n_input_voice_ending_commit)
                    if (!recognized || completed.isBlank()) {
                        releaseOutput()
                    } else if (!editable || originalTail.isBlank()) {
                        insertTranscript()
                    } else {
                        val baseline = completed
                        val displayed = transcript.text.toString()
                        val prefix = untouched.dropLast(originalTail.length)
                        val punctuation = VoiceQualityPreferences.autoPunctuation(context)
                        fun stillEditing() = valid() && !recording && finalizing &&
                            completed == baseline && transcript.text.toString() == displayed &&
                            keepCapturePermission()
                        reviewJob = service.lifecycleScope.launch {
                            val local = withContext(Dispatchers.Default) {
                                runCatching { SpeechEditor.draft(originalTail, punctuation) }
                                    .getOrDefault(originalTail)
                            }
                            if (!stillEditing()) return@launch
                            SpeechEditor.review(this, context.applicationContext, local) { revised ->
                                if (!stillEditing()) return@review
                                if (revised == originalTail) {
                                    insertTranscript()
                                    return@review
                                }
                                val suggestion = runCatching {
                                    val formatted = if ('\n' in revised) {
                                        VoiceHotwordNormalizer.normalize(revised, hotwords)
                                    } else VoiceFinalText.punctuate(context, language, revised, hotwords)
                                    prefix + formatted
                                }.getOrDefault(baseline)
                                try {
                                    reviewOrInsert(baseline, suggestion, prefix)
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    recordVoiceFailure("review", e)
                                    releaseOutput()
                                    showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank())
                                }
                            }
                        }
                    }
                  } catch (t: Throwable) {
                    // Whatever failed, leave the window usable and show the failure instead of
                    // dying inside the native callback thread.
                    recordVoiceFailure("final", t)
                    if (token != generation) return
                    releaseOutput()
                    runCatching { resetRecordUi(); hideVoiceRecovery() }
                    runCatching {
                        status.text = context.getString(R.string.i18n_input_voice_recognition_failed) +
                            (t.message?.let { ": $it" } ?: "")
                    }
                  }
                }
                override fun onError(exception: Exception?) {
                    if (token != generation) return
                    val error = exception ?: IllegalStateException(context.getString(R.string.i18n_input_voice_recognition_failed))
                    recover(error)
                }

                override fun onTimeout() = recover(null)

                private fun recover(error: Exception?) {
                    if (token != generation) return
                    try {
                        if (!keepCapturePermission()) return
                        if (error != null) recordVoiceFailure("decode", error)
                        val kind = error?.let { VoiceFailurePlan.kindOf(it) }
                        val stillValid = valid()
                        if (error != null) draft.takePreview(stillValid)?.let(::showPartial)
                        reportDroppedFrames()
                        closeRecording(discardDraft = !stillValid)
                        if (!stillValid || !active) return
                        val canCopy = transcript.text.isNotBlank()
                        if (kind == null) {
                            status.text = context.getString(R.string.i18n_input_voice_recording_ended_short)
                            showVoiceRecovery(canRetry = true, canCopy = canCopy)
                        } else {
                            status.text = if (kind == VoiceFailureKind.ENGINE) {
                                context.getString(
                                    R.string.i18n_input_voice_fail_engine,
                                    error?.message ?: context.getString(R.string.i18n_input_voice_recognition_failed)
                                )
                            } else context.getString(VoiceFailurePlan.messageRes(kind))
                            showVoiceRecovery(canRetry = true, canCopy = canCopy, kind = kind)
                        }
                    } catch (t: Throwable) {
                        recordVoiceFailure(if (error == null) "timeout-callback" else "error-callback", t)
                        runCatching { if (error == null) resetRecordUi() else closeRecording() }
                    }
                }
            }
            check(recorder.startListening(dictation.listen(::current, listener)))
            // startListening has verified AudioRecord.RECORDSTATE_RECORDING and started both workers.
            if (valid()) attempt.captureReady()
            captureRevision = service.directEditGeneration
            live = service.startVoiceOutput()
            recording = true
            if (::waveform.isInitialized) waveform.clear()
            if (::levelLabel.isInitialized) {
                lastLevelUpdateAt = 0L
                levelLabel.text = context.getString(R.string.i18n_input_voice_level, "0")
                levelLabel.visibility = View.VISIBLE
            }
            if (::duration.isInitialized) {
                duration.text = "00:00"
                duration.removeCallbacks(durationTicker)
                recordingStartedAt = android.os.SystemClock.elapsedRealtime()
                duration.post(durationTicker)
            }
            recordButton.text = context.getString(R.string.i18n_input_voice_stop)
            recordButton.contentDescription = context.getString(R.string.i18n_input_voice_stop_desc)
            recordButton.isEnabled = true
            recordButton.visibility = android.view.View.VISIBLE
            org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.toolActivity(characterOwner,
                org.fcitx.fcitx5.android.data.theme.CharacterScenePolicy.Activity.LISTENING)
            companionArt?.showPhase(ToolPhase.LISTENING)
            recordButton.postDelayed(recordingLimit,120_000L)
            status.text = context.getString(R.string.i18n_input_voice_transcribing)
        } catch (e: Throwable) {
            // Includes OOM from a large packed model and native Errors: a failed start must leave a
            // readable status and a working panel, never kill the process.
            runCatching { characterRecognitionResult(token, false) }
            reportDroppedFrames()
            recordVoiceFailure("start", e)
            runCatching { closeRecording() }.onFailure { recordVoiceFailure("start-close", it) }
            status.text = if (e is LinkageError) {
                context.getString(R.string.i18n_input_voice_engine_load_failed, VoiceModelMessage.linkageErrorDetail(e))
            } else {
                context.getString(R.string.i18n_input_voice_record_failed, e.message ?: e.javaClass.simpleName)
            }
            runCatching {
                showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = VoiceFailureKind.ENGINE)
            }.onFailure { recordVoiceFailure("start-recovery", it) }
        }
    }

    private fun stopIndicators() {
        if (::recordButton.isInitialized) {
            recordButton.removeCallbacks(recordingLimit)
            recordButton.removeCallbacks(finalizeWatchdog)
        }
        if (::duration.isInitialized) {
            duration.removeCallbacks(durationTicker)
            duration.text = "00:00"
        }
        if (::waveform.isInitialized) waveform.clear()
        resetLevelLabel()
    }

    private fun restoreRecordButton() {
        if (!::recordButton.isInitialized) return
        recordButton.text = context.getString(R.string.i18n_input_voice_record)
        recordButton.contentDescription = context.getString(R.string.i18n_input_voice_record_desc)
        recordButton.isEnabled = !loading
        recordButton.visibility = View.VISIBLE
    }

    private fun resetRecordUi() {
        if (!::recordButton.isInitialized) return
        stopIndicators()
        runCatching { service.endVoiceCaptureForeground() }
        recording = false
        restoreRecordButton()
        SharedCharacterScenes.toolActivity(characterOwner, CharacterScenePolicy.Activity.NONE)
        if (modelRefreshPending) {
            modelRefreshPending = false
            toolHandler.post { if (!loading && current()) prepareModel() }
        }
    }

    private fun stop() {
        companionArt?.showPhase(ToolPhase.TRANSCRIBING)
        recordButton.removeCallbacks(recordingLimit)
        recordButton.isEnabled = false; status.text = context.getString(R.string.i18n_input_voice_ending)
        runCatching { speech?.stop() }
            .onFailure { recordVoiceFailure("stop", it) }
        // Recognition callbacks can be dropped; recover the window instead of waiting forever.
        recordButton.postDelayed(finalizeWatchdog, if (pendingDecoder != null) ModelPreparationTimeoutMs + 15_000L else 15_000L)
    }

    private fun closeRecording(
        discardDraft: Boolean = false, keepStartup: Boolean = false, onReleased: () -> Unit = {}
    ) {
        if (!keepStartup) startup.cancel()
        releaseOutput()
        companionArt?.showPhase(null)
        autoStart.cancel(); insertionGuard.cancel()
        if (discardDraft) dictation.discard() else dictation.invalidate()
        clearPendingPartial()
        renderPartial = null
        termJob?.cancel()
        termJob = null
        uncorrectedDraft = null
        runCatching { service.endVoiceCaptureForeground() }.onFailure { recordVoiceFailure("foreground", it) }
        stopIndicators()
        pendingDecoder = null
        val oldSpeech = speech
        speech = null
        if (oldSpeech != null) {
            runCatching { oldSpeech.shutdown(onReleased) }.onFailure { failure ->
                recordVoiceFailure("close", failure)
                runCatching { onReleased() }
            }
        } else {
            runCatching { onReleased() }.onFailure { recordVoiceFailure("close", it) }
        }
        recording = false
        if (!discardDraft && completed.isNotBlank() && VoiceLanguagePolicy.supportsChineseTerms(language)) {
            normalizeTerms()
        }
        SharedCharacterScenes.toolActivity(characterOwner, CharacterScenePolicy.Activity.NONE)
        restoreRecordButton()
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
                if (active) keyboard.animate().translationX(0f).translationY(0f).setDuration(75).start()
            }.start()
    }

    private fun dispose(keepWarm: Boolean = false) {
        if (::keyboard.isInitialized) {
            keyboard.animate().cancel(); keyboard.translationX = 0f; keyboard.translationY = 0f
        }
        vocabularyJob?.cancel(); vocabularyJob = null
        modelGeneration++; modelPreparationJob?.cancel(); modelPreparationJob = null
        val oldModel = model
        val lease = warmToken
        val claim = residency
        residency = null
        warmToken = null
        model = null
        val owner = punctuationToken
        punctuationToken = null
        closeRecording(discardDraft = true) {
            if (oldModel == null && owner == null) return@closeRecording
            // Native shutdown can wait for a cold load. Never block the IME thread.
            Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable {
                if (oldModel != null) runCatching {
                    if (keepWarm && lease != null && AdaptiveInputPolicy.canPrewarm &&
                        ModelResidency.allows(claim)) {
                        WarmVoiceModel.recycle(lease, oldModel, service.applicationContext)
                    } else oldModel.release()
                }
                if (owner != null) runCatching { VoicePunctuation.release(owner) }
            })
        }
        if (::transcript.isInitialized) transcript.text = ""
        loading = false
    }

    override fun onAttached() {
        companionArt?.showPhase(ToolPhase.LISTEN_READY)
        try {
            attachPanel()
        } catch (t: Throwable) {
            // Opening the panel must never kill the IME: report and keep the parent keyboard alive.
            recordVoiceFailure("attach", t)
            runCatching {
                if (::status.isInitialized) {
                    status.text = context.getString(
                        R.string.i18n_input_voice_engine_load_failed,
                        VoiceEngineReport.describe(t)
                    )
                    showVoiceRecovery(canRetry = false, canCopy = false, kind = VoiceFailureKind.ENGINE)
                }
            }
        }
    }

    private fun attachPanel() {
        if(!toolEnabled()) { exitVoice();return }
        toolRevision=InputToolPreferences.revision(context,InputToolPreferences.voiceTool(language))
        active = true; connection = service.currentInputConnection; inputSession = service.inputSessionId
        panelDrawn = false
        val request = beginStartup()
        characterOwner = org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.openTool()
        InputToolPreferences.preferences(context).registerOnSharedPreferenceChangeListener(toolListener)
        VoiceModelEvents.addListener(modelInstallListener)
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
        if (service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            prepareForRecording(request)
        }
        else {
            status.text = context.getString(VoiceFailurePlan.messageRes(VoiceFailureKind.PERMISSION))
            recordButton.isEnabled = true
            showVoiceRecovery(canRetry = true, canCopy = false, kind = VoiceFailureKind.PERMISSION)
        }
    }

    override fun onDetached() {
        releaseCandidateBar()
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterOwner); characterOwner = 0L
        clearCandidates()
        InputToolPreferences.preferences(context).unregisterOnSharedPreferenceChangeListener(toolListener)
        VoiceModelEvents.removeListener(modelInstallListener)
        toolHandler.removeCallbacksAndMessages(null)
        if (::keyboard.isInitialized) keyboard.release()
        popup.dismissAll();active = false; connection = null
        runCatching { dispose(keepWarm = !loading && !modelRefreshPending) }.onFailure { recordVoiceFailure("detach", it) }
        completed = ""; transcript.text = "" }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterOwner); characterOwner = 0L
        clearCandidates()
        active = false; connection = null
        runCatching { dispose() }.onFailure { recordVoiceFailure("start-input", it) }
        completed = ""; transcript.text = ""
        VoiceModelEvents.removeListener(modelInstallListener)
    }

    override fun onCreateBarExtension(): View? = null
}
