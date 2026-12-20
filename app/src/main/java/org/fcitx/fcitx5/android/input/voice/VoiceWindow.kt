/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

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
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import android.widget.FrameLayout
import org.fcitx.fcitx5.android.input.dependency.fcitx
import com.google.android.material.button.MaterialButton
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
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
import org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.core.runtime.ModelResidency
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.data.theme.themeBackground
import timber.log.Timber
import org.fcitx.fcitx5.android.data.theme.themeText
import org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow
import org.fcitx.fcitx5.android.ui.common.materialThemedContext
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.mechdancer.dependency.manager.must
import com.k2fsa.sherpa.onnx.OnlineRecognizer

/** Offline voice session; recording and models are disposed independently of Fcitx. */
class VoiceWindow(language: String) : InputWindow.ExtendedInputWindow<VoiceWindow>(), InputBroadcastReceiver {
    // 方言模式已取消：机器上残留的 wu/mixed 偏好统一回落到中文，避免加载不存在的模型。
    private var language: String = VoiceLanguagePolicy.effectiveLanguage(language)
    private val service by manager.inputMethodService()

    /** Bundled Silero VAD for auto-endpointing; built on the recorder worker thread. */
    private fun voiceVadFactory(): (() -> VoiceVad?)? =
        if (VoiceVadSettings.enabled(service)) ({ VoiceVad(service) }) else null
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
    private var active = false
    private var toolRevision=0L
    private val toolHandler=android.os.Handler(android.os.Looper.getMainLooper())
    private val toolListener=android.content.SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        val chosen=language
        if(key==InputToolPreferences.voiceTool(chosen).key && !toolEnabled()) toolHandler.post {
            if(active && language==chosen) { dispose();modes.returnToMode() }
        }
    }
    private fun toolEnabled()=InputToolPreferences.enabled(context,InputToolPreferences.voiceTool(language))
    private fun toolCurrent()=toolEnabled() && toolRevision==InputToolPreferences.revision(context,InputToolPreferences.voiceTool(language))
    private val dictation = VoiceDictationSession()
    private val generation get() = dictation.generation
    private var modelGeneration = 0L
    private var punctuationToken: Any? = null
    private var modelPreparationJob: Job? = null
    private var model: OnlineRecognizer? = null
    private var warmToken: Long? = null
    private var residency: ModelResidency.Lease? = null
    private var speech: OfflineRecorder? = null
    private var live: org.fcitx.fcitx5.android.input.LiveEditorOutput? = null
    private var finalizing = false

    private val stylePrefs by lazy { context.getSharedPreferences("hy-languages", 0) }
    private val dictationStyle get() = stylePrefs.getInt("dictation_style", -1).takeIf { it in 0..6 } ?: -1
    private lateinit var styleButton: MaterialButton
    private lateinit var review: LinearLayout
    private var rewriteClient: org.fcitx.fcitx5.android.input.translation.TranslationClient? = null

    private fun chooseStyle() {
        if (!current() || rewriteClient != null || insertionGuard.busy()) return
        val styles = listOf(context.getString(R.string.hy_dictation_literal)) +
            context.getString(R.string.hy_tone).split(",")
        org.fcitx.fcitx5.android.ui.common.glassPopup(materialContext, styleButton).apply {
            styles.forEachIndexed { i, name ->
                menu.add(0, i + 1, i, name).isChecked = i == dictationStyle + 1
            }
            menu.setGroupCheckable(0, true, true)
            setOnMenuItemClickListener {
                if (current() && rewriteClient == null) {
                    stylePrefs.edit().putInt("dictation_style", it.itemId - 2).apply()
                    styleButton.text = it.title
                }
                true
            }
            show()
        }
    }

    private fun closeReview() {
        rewriteClient?.close()
        rewriteClient = null
        if (!::review.isInitialized || review.visibility == View.GONE) return
        review.removeAllViews()
        review.visibility = View.GONE
        keyboard.visibility = View.VISIBLE
        styleButton.visibility = View.VISIBLE
        recordButton.visibility = View.VISIBLE
        styleButton.isEnabled = true
        recordButton.isEnabled = !loading
        status.isEnabled = true
    }

    private fun finishDictation() {
        val style = dictationStyle
        val original = transcript.text.toString()
        if (!DictationRewrite.shouldRun(original, style)) return insertTranscript()
        val token = generation
        val owner = live
        val lang = org.fcitx.fcitx5.android.data.translation.HyRewrite.speechLanguage(original)
        fun valid() = current() && token == generation && !recording && live === owner &&
            (owner?.let { !it.interrupted } ?: (captureRevision == service.directEditGeneration)) &&
            transcript.text.toString() == original
        fun preserveDraft() {
            if (token != generation) return
            closeReview()
            if (!current()) return
            status.text = context.getString(R.string.hy_change)
            showVoiceRecovery(canRetry = false, canCopy = transcript.text.isNotBlank())
        }
        // Some editors don't support a live composing span. Don't start a costly
        // rewrite once the fallback insertion point has already been invalidated.
        if (!valid()) return preserveDraft()
        fun accept(value: String) {
            if (!valid()) return preserveDraft()
            closeReview()
            completed = value
            transcript.text = value
            insertTranscript()
        }
        companionArt?.showPhase(ToolPhase.REWRITING)
        val styleName = context.getString(R.string.hy_tone).split(",")[style]
        status.text = context.getString(R.string.hy_dictation_busy, styleName)
        recordButton.visibility = View.GONE
        styleButton.visibility = View.GONE
        recordButton.isEnabled = false
        styleButton.isEnabled = false
        status.isEnabled = false
        keyboard.visibility = View.GONE
        val draft = TextView(materialContext).apply {
            textSize = 17f
            setPadding(dp(16), dp(8), dp(16), dp(8))
            themeText(theme) { it.candidateTextColor }
            text = original
        }
        val actions = LinearLayout(materialContext)
        actions.addView(button(context.getString(R.string.hy_dictation_original)) { accept(original) },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        review.addView(ScrollView(materialContext).apply { addView(draft) }, LinearLayout.LayoutParams(-1, 0, 1f))
        review.addView(actions)
        review.visibility = View.VISIBLE
        val prepared = DictationRewrite.styled(original, style)
        var selected = false
        var currentDraft = original
        fun showDraft(value: String) {
            if (currentDraft == original) {
                actions.addView(button(context.getString(R.string.hy_dictation_accept), true) {
                    val choice = currentDraft
                    if (!valid() || (owner != null && !owner.preview(choice))) {
                        preserveDraft()
                    } else {
                        selected = true
                        rewriteClient?.close()
                        status.text = context.getString(R.string.hy_dictation_review)
                        actions.removeAllViews()
                        // Undo changes only the owned preview. Finish remains the sole commit.
                        var showingOriginal = false
                        lateinit var toggle: MaterialButton
                        toggle = button(context.getString(R.string.undo)) {
                            val next = if (showingOriginal) choice else original
                            if (!valid() || (owner != null && !owner.preview(next))) {
                                preserveDraft()
                            } else {
                                showingOriginal = !showingOriginal
                                draft.text = next
                                toggle.text = context.getString(if (showingOriginal) R.string.hy_dictation_accept else R.string.undo)
                            }
                        }
                        actions.addView(toggle, LinearLayout.LayoutParams(0, dp(48), 1f))
                        actions.addView(button(context.getString(R.string.done), true) { accept(if (showingOriginal) original else choice) },
                            LinearLayout.LayoutParams(0, dp(48), 1f))
                    }
                }, LinearLayout.LayoutParams(0, dp(48), 1f))
            }
            currentDraft = value
            draft.text = value
        }
        if (prepared != original) {
            showDraft(prepared)
            status.text = context.getString(R.string.hy_dictation_review)
        }
        val client = org.fcitx.fcitx5.android.input.translation.TranslationClient(context.applicationContext) { value, _ ->
            if (token != generation) return@TranslationClient
            // Once the draft is ready, review and undo only need the text.
            // Release the worker binding while waiting for the user's decision.
            rewriteClient?.close()
            if (!selected) {
                if (!valid()) {
                    preserveDraft()
                } else {
                    val model = DictationRewrite.choose(original, DictationRewrite.clean(original), value)
                    val best = if (model == original || model == DictationRewrite.clean(original)) prepared else model
                    if (best == original) {
                        status.text = context.getString(R.string.hy_dictation_kept)
                        draft.text = original
                        companionArt?.showPhase(ToolPhase.READING)
                    } else {
                        status.text = context.getString(R.string.hy_dictation_review)
                        companionArt?.showPhase(ToolPhase.READING)
                        showDraft(best)
                    }
                }
            }
        }
        rewriteClient = client
        if (DictationRewrite.needsModel(original, prepared, style)) {
            client.request(lang, lang, DictationRewrite.clean(original), style, dictation = true)
        } else {
            status.text = context.getString(R.string.hy_dictation_review)
            companionArt?.showPhase(ToolPhase.READING)
        }
    }

    private fun releaseOutput() {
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
    private var pendingPartial by dictation::pendingPartial
    private var partialScheduled = false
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
            val elapsed = (android.os.SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0L)
            val seconds = elapsed / 1000
            duration.text = String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
            duration.postDelayed(this, 1000L - elapsed % 1000L)
        }
    }
    private val renderPartial = Runnable {
        partialScheduled = false
        if (current()) pendingPartial?.let {
            val display = VoiceTextFormatter.appendPartial(language, completed, it)
            // Confidence may have changed while the text stayed identical. Avoid triggering
            // another TextWatcher pass and writing that same preview to the host editor.
            val currentText = transcript.text
            if (!android.text.TextUtils.equals(currentText, display)) {
                // Replace only the unstable tail in our own view. The host still receives a
                // single owned composing span, never deleteSurroundingText.
                if (currentText is android.text.Editable) {
                    val start = VoiceDictationSession.stablePrefix(currentText, display)
                    currentText.replace(start, currentText.length, display, start, display.length)
                } else transcript.setText(display, TextView.BufferType.EDITABLE)
            }
        }
        pendingPartial = null
    }

    companion object {
        private val modelPreparationLock = Any()
        private const val ModelPreparationTimeoutMs = 90_000L
        // G107: the numeric level label updates at most 15 times per second (>=66ms apart).
        private const val LevelLabelIntervalMs = 66L
    }

    private fun clearPendingPartial() {
        if (::transcript.isInitialized) transcript.removeCallbacks(renderPartial)
        partialScheduled = false
        pendingPartial = null
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private fun button(label: String, prominent: Boolean = false, action: () -> Unit) = MaterialButton(materialContext).apply {
        text = label; isAllCaps = false; textSize = 14f
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48)
        setPadding(dp(8), 0, dp(8), 0)
        theme.bind(this) { view, palette ->
            view.backgroundTintList = ColorStateList.valueOf(if (prominent) palette.accentKeyBackgroundColor else palette.altKeyBackgroundColor)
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
            themeText(theme) { it.candidateCommentColor }
        }
        waveform = VoiceWaveformView(materialContext).apply {
            theme.bind(this) { view, palette -> view.barColor = palette.candidateTextColor }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        duration = TextView(materialContext).apply {
            text = "00:00"
            textSize = 11f
            gravity = android.view.Gravity.CENTER
            themeText(theme) { it.candidateCommentColor }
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
            themeText(theme) { it.candidateCommentColor }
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
                val currentStyle = context.getString(R.string.hy_tone).split(",").getOrNull(dictationStyle)
                styleButton = button(currentStyle ?: context.getString(R.string.hy_dictation_literal)) { chooseStyle() }
                styleButton.contentDescription = context.getString(R.string.hy_dictation_style)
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
                compact(styleButton, 54, 0)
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
        keyboard = EmbeddedKeyboardSurface(context, theme,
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
            orientation = LinearLayout.VERTICAL; themeBackground(theme) { it.keyboardColor }
            addView(statusScroll, LinearLayout.LayoutParams(-1, statusViewportHeightPx))
            addView(candidateScroll, LinearLayout.LayoutParams(-1, dp(48)))
            org.fcitx.fcitx5.android.data.theme.GlassSurface.bind(candidateScroll, theme)
            candidateHost = FrameLayout(materialContext).apply { visibility = View.GONE }
            org.fcitx.fcitx5.android.data.theme.GlassSurface.bind(candidateHost, theme)
            addView(candidateHost, LinearLayout.LayoutParams(-1, dp(48)))
            review = LinearLayout(materialContext).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            addView(review, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(keyboard, LinearLayout.LayoutParams(-1, 0, 1f))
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
            autoStart.request(service.inputSessionId, service.currentInputConnection)
            prepareModel()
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
        if (!current() || !::candidateRow.isInitialized) return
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
            ::current, ::clearCandidates, ::setCandidateRowVisible,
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
                        context.getString(R.string.i18n_input_voice_restore_recognition) -> { uncorrectedDraft?.let { completed = it; transcript.text = it }; uncorrectedDraft=null; return@setOnMenuItemClickListener true }
                    }
                    val target=when(item.title.toString()) {
                        else -> language
                    }
                    if(!InputToolPreferences.enabled(context,InputToolPreferences.voiceTool(target))) {
                        status.text=context.getString(R.string.i18n_input_voice_language_disabled)
                        return@setOnMenuItemClickListener true
                    }
                    dispose(); completed="";transcript.text=""
                    language=target
                    toolRevision=InputToolPreferences.revision(context,InputToolPreferences.voiceTool(language))
                    prepareModel()
                };true
            }; show()
        }
    }

    /**
     * Apply optional neural punctuation, falling back to deterministic rules once.
     *
     * Only the text appended since the previous final segment is punctuated again
     * ([punctuateFrom]); already finalized text is kept verbatim so a second final result cannot
     * duplicate or rewrite punctuation that was appended earlier.
     */
    private fun finishDraft(punctuateFrom: Int = 0) {
        completed = VoiceDraftFinalizer.finish(completed, punctuateFrom) {
            VoiceFinalText.punctuate(context, language, it, hotwords)
        }
        transcript.text = completed
    }

    /**
     * Restore only a verified live span. A moved cursor invalidates ownership.
     */
    private fun cancelDictation() {
        if (!active) return
        if (::status.isInitialized) status.text = context.getString(R.string.i18n_input_voice_cancelled)
        dispose()
        modes.returnToMode()
    }

    private fun insertTranscript() {
        if (rewriteClient != null) return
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
                if(current() && token==generation && !recording && transcript.text.isBlank()) modes.returnToMode()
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
            if (terms.substitutions == 0 || terms.text == original) return@launch
            if (!current() || recording || token != generation || completed != original ||
                transcript.text.toString() != original) return@launch
            uncorrectedDraft = original
            completed = terms.text
            transcript.text = completed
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

    private fun showModelPreflightFailure(state: VoiceModelStatus.State) {
        loading = false
        // A pack that cannot even be probed is never the standard pack's fault: turn the risky
        // opt-in off and record why, so the next launch starts on the base model instead of
        // repeating the same native failure.
        if (state is VoiceModelStatus.State.EngineLoadFailed) {
            VoiceQualityPreferences.disableAfterEngineFailure(service, state.reason)
        }
        // A missing/incomplete pack is worth retrying after a download; a broken native engine is
        // not, so the record button stays disabled until the process is restarted.
        val engineFailure = state is VoiceModelStatus.State.EngineLoadFailed
        recordButton.isEnabled = !engineFailure
        status.text = if (VoiceEngineReport.usesArmTranslation())
            context.getString(R.string.i18n_input_voice_asr_incompatible)
        else VoiceModelMessage.describe(context, state)
        showVoiceRecovery(
            canRetry = !engineFailure,
            canCopy = transcript.text.isNotBlank(),
            kind = if (engineFailure) VoiceFailureKind.ENGINE else VoiceFailureKind.MODEL_MISSING
        )
    }

    /**
     * 高音质模型加载抛异常（LinkageError、OOM、native abort 以 Error 形式抛出）时自愈：
     * 关掉高精度开关并记录原因，然后用标准中文模型重试一次。开关已经关掉，
     * [SherpaVoiceModels.recognitionLanguage] 下一次必定解析到标准包，不会反复撞同一个崩溃源。
     *
     * @return true 表示失败已按回退处理，调用方不应再展示普通失败面板。
     */
    private fun recoverFromHighAccuracyFailure(error: Throwable): Boolean {
        val detail = (error.message ?: error.javaClass.simpleName).trim().take(160)
        if (!VoiceHighAccuracyRisk.retryWithDefaultModel(
                VoiceQualityPreferences.disableAfterEngineFailure(service, detail)
            )
        ) return false
        runCatching { Timber.w(error, "high accuracy voice model failed; falling back to standard model") }
        status.text = context.getString(R.string.i18n_input_voice_hq_fallback)
        loading = false
        if (::recordButton.isInitialized) recordButton.isEnabled = true
        hideVoiceRecovery()
        service.lifecycleScope.launch {
            // Let the failing coroutine unwind (it still owns the model lock) before rebuilding.
            delay(200)
            if (current() && !active) prepareModel()
        }
        return true
    }

    private fun prepareModel() {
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
        // No private model directory is needed. The IO worker checks APK assets before JNI.
        val preflight = runCatching {
            val language = SherpaVoiceModels.recognitionLanguage(service, chosenLanguage)
            val files = if (language == SherpaVoiceModels.BILINGUAL) VoiceModelStatus.State.Ready
                else VoiceModelStatus.streaming(SherpaVoiceModels.directory(service, language), language)
            if (files == VoiceModelStatus.State.Ready) VoiceModelStatus.engine(VoiceEngineReport.snapshot(service))
            else files
        }
        val modelState = preflight.getOrElse { failure ->
            loading = false
            recordButton.isEnabled = true
            recordVoiceFailure("preflight", failure)
            status.text = context.getString(
                R.string.i18n_input_voice_engine_load_failed,
                failure.message ?: failure.javaClass.simpleName
            )
            showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = VoiceFailureKind.ENGINE)
            return
        }
        if (modelState != VoiceModelStatus.State.Ready) {
            // Release the loading gate: otherwise every later tap is ignored and the panel looks
            // permanently broken after one failed pre-flight.
            loading = false
            if (::recordButton.isInitialized) recordButton.isEnabled = true
            showModelPreflightFailure(modelState)
            return
        }
        residency = ModelResidency.enter(ModelResidency.Kind.VOICE, WarmVoiceModel::trim)
        // Optional neural punctuation: warm it up off the critical path so the first final result
        // normally finds a loaded model, while a slow load still falls back to the rule punctuator.
        // 神经标点（75MB）只在内存宽裕时预热：它只影响标点质量，却和识别器叠加最容易把进程顶爆。
        val memory = VoiceMemoryGuard.snapshot(service)
        if (VoiceLanguagePolicy.supportsChineseTerms(chosenLanguage) && memory.preloadPunctuation &&
            !AdaptiveInputPolicy.powerSave &&
            VoiceQualityPreferences.neuralPunctuation(service)
        ) {
            val owner = VoicePunctuation.claim()
            punctuationToken = owner
            service.lifecycleScope.launch(Dispatchers.IO) {
                runCatching { VoicePunctuation.prepare(service, owner) }
            }
        }
        modelPreparationJob = service.lifecycleScope.launch {
            var loaded: OnlineRecognizer? = null
            var lease: Long? = null
            var loadedHotwords: List<String> = emptyList()
            // 本次 prepare 实际加载的目录是否走了高精度包。catch 里据此决定是否自愈回退；
            // 之前用 chosenLanguage == cn-hq 判断，但面板只会传 cn/en，标记从未落过盘。
            var usedHighAccuracy = false
            try {
                withTimeout(ModelPreparationTimeoutMs) {
                withContext(Dispatchers.IO) {
                    val coroutine = currentCoroutineContext()
                    synchronized(modelPreparationLock) {
                        coroutine.ensureActive()
                        val selectedModel = SherpaVoiceModels.recognitionLanguage(service, chosenLanguage)
                        val usesHighAccuracy = selectedModel == SherpaVoiceModels.CHINESE_HQ
                        usedHighAccuracy = usesHighAccuracy
                        // 高精度包在个别机型上加载时会把整个 IME 进程带走（无 Java 栈、无 tombstone）。
                        // 原生崩溃接不住，只能在加载前落一个 attempt 标记，成功后再清掉；
                        // 下次启动若看到未完成的 attempt，就自动关掉这个开关，避免崩溃循环。
                        if (usesHighAccuracy) VoiceQualityPreferences.beginHighAccuracyAttempt(service)
                        val (ticket, cached) = WarmVoiceModel.claim()
                        if (selectedModel == SherpaVoiceModels.BILINGUAL && memory.preloadPunctuation &&
                            !AdaptiveInputPolicy.powerSave) {
                            lease = ticket
                            loaded = cached
                        } else {
                            cached?.release()
                        }
                        if (loaded == null) loaded = SherpaVoiceModels.createRecognizer(service, chosenLanguage)
                        if (usesHighAccuracy) VoiceQualityPreferences.finishHighAccuracyAttempt(service)
                        coroutine.ensureActive()
                        if (VoiceLanguagePolicy.supportsChineseTerms(chosenLanguage)) {
                            // Text-layer hotword normalisation only; a broken/empty personal
                            // dictionary must leave dictation untouched.
                            loadedHotwords = try {
                                org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager.voiceVocabularyForCorrection()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                emptyList()
                            }
                        }
                    }
                }
                }
                if (token != modelGeneration || !current() || language != chosenLanguage) return@launch
                val previousModel = model
                model = loaded; loaded = null
                warmToken = lease
                if (previousModel != null) Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext,
                    Runnable { runCatching { previousModel.release() } })
                hotwords = loadedHotwords.take(200)
                loading = false; recordButton.isEnabled = true
                companionArt?.showPhase(ToolPhase.LISTEN_READY)
                status.text = context.getString(R.string.i18n_input_voice_ready)
                if(autoStart.consume(service.inputSessionId,service.currentInputConnection))start()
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
                    if (VoiceHighAccuracyRisk.shouldFallback(usedHighAccuracy, e) &&
                        recoverFromHighAccuracyFailure(e)
                    ) return@launch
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
                    if (VoiceHighAccuracyRisk.shouldFallback(usedHighAccuracy, e) &&
                        recoverFromHighAccuracyFailure(e)
                    ) return@launch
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
                    if (VoiceHighAccuracyRisk.shouldFallback(usedHighAccuracy, e) &&
                        recoverFromHighAccuracyFailure(e)
                    ) return@launch
                    status.text = context.getString(
                        R.string.i18n_input_voice_model_failed,
                        e.message ?: e.javaClass.simpleName
                    )
                    showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = VoiceFailureKind.ENGINE)
                }
            } finally {
                if (token == modelGeneration && loading) {
                    loading = false
                    if (::recordButton.isInitialized) recordButton.isEnabled = true
                }
                runCatching { loaded?.release() }
            }
        }
    }

    /**
     * Single entry point for the record button. [VoiceStartPolicy] keeps a double tap from asking
     * for a second native recorder while the first one is still being created.
     */
    private fun onRecordClick() {
        if (rewriteClient != null) return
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
            VoiceStartPolicy.Action.PREPARE_MODEL -> {
                autoStart.request(service.inputSessionId, service.currentInputConnection)
                prepareModel()
            }
            VoiceStartPolicy.Action.REQUEST_PERMISSION -> requestRecordPermission()
            VoiceStartPolicy.Action.IGNORE -> Unit
        }
    }

    private fun hasRecordPermission(): Boolean = runCatching {
        service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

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

    private fun start() {
        if (!current() || recording || loading || insertionGuard.busy()) return
        if (!hasRecordPermission()) {
            requestRecordPermission()
            return
        }
        hideVoiceRecovery()
        reportedDroppedFrames = 0
        val ready = VoiceModelPlan.ready(language, model != null)
        if (!ready) {
            autoStart.request(service.inputSessionId,service.currentInputConnection);prepareModel(); return
        }
        val engine = runCatching { VoiceEngineReport.snapshot(service) }.getOrElse { failure ->
            recordVoiceFailure("engine-report", failure)
            status.text = context.getString(
                R.string.i18n_input_voice_engine_load_failed,
                failure.message ?: failure.javaClass.simpleName
            )
            recordButton.isEnabled = false
            showVoiceRecovery(
                canRetry = false,
                canCopy = transcript.text.isNotBlank(),
                kind = VoiceFailureKind.ENGINE
            )
            return
        }
        if (!engine.ok) {
            status.text = context.getString(R.string.i18n_input_voice_engine_load_failed, engine.reason())
            recordButton.isEnabled = false
            showVoiceRecovery(
                canRetry = false,
                canCopy = transcript.text.isNotBlank(),
                kind = VoiceFailureKind.ENGINE
            )
            return
        }
        closeRecording()
        transcript.text = completed
        val initialLength = completed.length
        val token = generation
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
                val currentModel = requireNotNull(model)
                val decoder = SherpaStreamingVoiceDecoder(currentModel, currentModel.createStream())
                OfflineRecorder(decoder, levelListener, voiceVadFactory()).also { speech = it }
            }
            val listener = object : VoiceRecognitionListener {
                private val decoderResults = VoiceHypotheses(initialLength)
                private fun append(hypothesis: String) {
                    if (!valid()) return
                    try {
                        clearPendingPartial()
                        completed = decoderResults.accept(hypothesis, language, completed) {
                            VoiceQualityPreferences.autoPunctuation(context)
                        }
                        transcript.text = completed
                    } catch (t: Throwable) {
                        recordVoiceFailure("result", t)
                    }
                }
                override fun onPartialResult(hypothesis: String?) {
                    if (!valid()) return
                    try {
                        pendingPartial = decoderResults.preview(hypothesis, pendingPartial) ?: return
                        if (!partialScheduled) {
                            partialScheduled = true
                            transcript.postDelayed(renderPartial, AdaptiveInputPolicy.partialUpdateMs)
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
                    if (valid()) {
                        finalizing = true
                        append(hypothesis.orEmpty())
                        finishDraft(initialLength)
                    }
                    reportDroppedFrames()
                    resetRecordUi()
                    hideVoiceRecovery()
                    if (!valid()) {
                        dictation.discard()
                        clearPendingPartial()
                        transcript.text = ""
                        if (active) {
                            status.text = context.getString(R.string.i18n_input_voice_recording_ended_short)
                            showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank())
                        }
                        return
                    }
                    val recognized = dictation.hasNewSpeech(initialLength)
                    characterRecognitionResult(token, recognized)
                    status.text = if (!recognized) context.getString(R.string.i18n_input_voice_no_speech)
                        else context.getString(R.string.i18n_input_voice_ending_commit)
                    // Commit only the original final recognition, never partials or silent rewrites.
                    // insertTranscript checks the captured connection/session again after native work.
                    if (recognized) finishDictation() else releaseOutput()
                  } catch (t: Throwable) {
                    // Whatever failed, leave the window usable and show the failure instead of
                    // dying inside the native callback thread.
                    recordVoiceFailure("final", t)
                    runCatching { resetRecordUi(); hideVoiceRecovery() }
                    runCatching {
                        status.text = context.getString(R.string.i18n_input_voice_recognition_failed) +
                            (t.message?.let { ": $it" } ?: "")
                    }
                  }
                }
                override fun onError(exception: Exception?) {
                  if (token != generation) return
                  try {
                    val error = exception ?: IllegalStateException(context.getString(R.string.i18n_input_voice_recognition_failed))
                    recordVoiceFailure("decode", error)
                    val kind = VoiceFailurePlan.kindOf(error)
                    val stillValid = valid()
                    pendingPartial?.let { transcript.text = VoiceTextFormatter.appendPartial(language, completed, it) }
                    reportDroppedFrames()
                    closeRecording()
                    if (stillValid && active) {
                        status.text = if (kind == VoiceFailureKind.ENGINE) {
                            context.getString(
                                R.string.i18n_input_voice_fail_engine,
                                error.message ?: context.getString(R.string.i18n_input_voice_recognition_failed)
                            )
                        } else {
                            context.getString(VoiceFailurePlan.messageRes(kind))
                        }
                        showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = kind)
                    }
                  } catch (t: Throwable) {
                    recordVoiceFailure("error-callback", t)
                    runCatching { closeRecording() }
                  }
                }
                override fun onTimeout() {
                  if (token != generation) return
                  try {
                    val stillValid = valid()
                    reportDroppedFrames()
                    closeRecording()
                    if (stillValid && active) {
                        status.text = context.getString(R.string.i18n_input_voice_recording_ended_short)
                        showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank())
                    }
                  } catch (t: Throwable) {
                    recordVoiceFailure("timeout-callback", t)
                    runCatching { resetRecordUi() }
                  }
                }
            }
            check(recorder.startListening(dictation.listen(::current, listener)))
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

    private fun resetRecordUi() {
        if (!::recordButton.isInitialized) return
        recordButton.removeCallbacks(recordingLimit)
        recordButton.removeCallbacks(finalizeWatchdog)
        if (::duration.isInitialized) {
            duration.removeCallbacks(durationTicker)
            duration.text = "00:00"
        }
        if (::waveform.isInitialized) waveform.clear()
        resetLevelLabel()
        runCatching { service.endVoiceCaptureForeground() }
        recording = false
        recordButton.text = context.getString(R.string.i18n_input_voice_record)
        recordButton.contentDescription = context.getString(R.string.i18n_input_voice_record_desc)
        recordButton.isEnabled = !loading
        recordButton.visibility = android.view.View.VISIBLE
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.toolActivity(characterOwner,
            org.fcitx.fcitx5.android.data.theme.CharacterScenePolicy.Activity.NONE)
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
        recordButton.postDelayed(finalizeWatchdog, 10_000L)
    }

    private fun closeRecording(discardDraft: Boolean = false, onReleased: () -> Unit = {}) {
        releaseOutput()
        companionArt?.showPhase(null)
        autoStart.cancel(); insertionGuard.cancel()
        if(::recordButton.isInitialized)recordButton.removeCallbacks(recordingLimit)
        if (discardDraft) dictation.discard() else dictation.invalidate()
        clearPendingPartial(); termJob?.cancel(); termJob = null; uncorrectedDraft = null
        runCatching { service.endVoiceCaptureForeground() }.onFailure { recordVoiceFailure("foreground", it) }
        if (::duration.isInitialized) {
            duration.removeCallbacks(durationTicker)
            duration.text = "00:00"
        }
        if (::waveform.isInitialized) waveform.clear()
        resetLevelLabel()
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
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.toolActivity(characterOwner,
            org.fcitx.fcitx5.android.data.theme.CharacterScenePolicy.Activity.NONE)
        if (::recordButton.isInitialized) { recordButton.text = context.getString(R.string.i18n_input_voice_record); recordButton.isEnabled = !loading; recordButton.visibility = android.view.View.VISIBLE }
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
        closeReview()
        if (::keyboard.isInitialized) {
            keyboard.animate().cancel(); keyboard.translationX = 0f; keyboard.translationY = 0f
        }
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
                        WarmVoiceModel.recycle(lease, oldModel)
                    } else oldModel.release()
                }
                if (owner != null) runCatching { VoicePunctuation.release(owner) }
            })
        }
        clearPendingPartial()
        if (::transcript.isInitialized) transcript.text = ""
        loading = false
    }

    override fun onAttached() {
        companionArt?.showPhase(ToolPhase.LISTEN_READY)
        if (::styleButton.isInitialized) styleButton.text =
            context.getString(R.string.hy_tone).split(",").getOrNull(dictationStyle)
                ?: context.getString(R.string.hy_dictation_literal)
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
        if(!toolEnabled()) { modes.returnToMode();return }
        toolRevision=InputToolPreferences.revision(context,InputToolPreferences.voiceTool(language))
        active = true; connection = service.currentInputConnection; inputSession = service.inputSessionId
        characterOwner = org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.openTool()
        InputToolPreferences.preferences(context).registerOnSharedPreferenceChangeListener(toolListener)
        VoiceModelEvents.addListener(modelInstallListener)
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
        if (service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            autoStart.request(inputSession,connection);prepareModel()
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
        keyboard.release();popup.dismissAll();active = false; connection = null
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
