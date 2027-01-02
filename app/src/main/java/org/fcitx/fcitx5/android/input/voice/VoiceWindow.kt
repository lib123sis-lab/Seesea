/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.prefs.VoiceQualityPreferences
import org.fcitx.fcitx5.android.data.theme.ToolPhase

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.InputToolPreferences
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.FcitxEvent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.data.theme.CharacterCoordinator
import org.fcitx.fcitx5.android.data.theme.CharacterScenePolicy
import org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import timber.log.Timber
import org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.mechdancer.dependency.manager.must

/** Offline voice session; recording and models are disposed independently of Fcitx. */
class VoiceWindow(language: String, private var requestedAt: Long = 0L, private val inline: Boolean = false) : InputWindow.ExtendedInputWindow<VoiceWindow>(), InputBroadcastReceiver {
    // 方言模式已取消：机器上残留的 wu/mixed 偏好统一回落到中文，避免加载不存在的模型。
    private val language: String = VoiceLanguagePolicy.effectiveLanguage(language)
    private val service by manager.inputMethodService()

    /** Bundled Silero VAD for auto-endpointing; built on the recorder worker thread. */
    private fun voiceVadFactory(): (() -> VoiceVad?)? =
        if (!VoiceEngineReport.usesArmTranslation() && VoiceVadSettings.enabled(service)) ({ VoiceVad(service) }) else null
    private val modes: InputModeController by manager.must()
    private val autoStart = VoiceAutoStart()
    private val dictation = VoiceDictationSession()
    private val panel: VoiceWindowPanel = VoiceWindowPanel(manager, inline, ::current, { active }, { start() }, ::retryVoice)
    private val editor: VoiceDraftEditor = VoiceDraftEditor(
        panel, this.language, dictation, ::current, { recording }, ::keepCapturePermission,
        ::exitVoice, ::clearDraft, { hotwords }, ::recordVoiceFailure
    )
    private val controls get() = panel.controls
    private val insertionGuard get() = panel.insertionGuard
    private val companionArt get() = if (panel.initialized) controls.companionArt else null
    override val additionalHeightPx get() = panel.additionalHeightPx
    private val recordingLimit = Runnable { if (current() && recording) stop() }
    /**
     * Safety net for a dropped final callback or a stalled native finalization. Without it the
     * window can stay on "converting" forever with no way to leave the state.
     */
    private val finalizeWatchdog = Runnable {
        if (!active || !recording) return@Runnable
        runCatching {
            if (panel.initialized) status.text = context.getString(R.string.i18n_input_voice_recognition_timeout)
            reportDroppedFrames()
            closeRecording()
            panel.showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank())
        }.onFailure { recordVoiceFailure("watchdog", it) }
    }
    override val useTransitions = false
    override val hideOrdinaryBar = true
    override val title: String = ""
    override val showTitle = false
    private val status get() = controls.status
    private val transcript get() = controls.transcript
    private val recordButton get() = controls.recordButton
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
    private val generation get() = dictation.generation
    private var modelGeneration = 0L
    private var modelPreparationJob: Job? = null
    private var vocabularyJob: Job? = null
    private var pendingDecoder: PendingVoiceDecoder? = null
    private val startup = VoiceStartupTiming(android.os.SystemClock::elapsedRealtime) { event ->
        Timber.i("voice startup request=%d stage=%s ms=%d model=%s frame=%s",
            event.id, event.stage, event.ms, event.model ?: "-", event.frame ?: "-")
    }
    private val models = VoiceModelSession()
    private val model get() = models.model
    private var speech: OfflineRecorder? = null
    private var recording = false
    private var characterOwner = 0L
    private var completed by dictation::completed
    private var loading = false
    private var connection: InputConnection? = null
    private var inputSession = -1L
    private var renderPartial: Runnable? = null
    private var hotwords: List<String> = emptyList()
    private var modelRefreshPending = false
    private val modelInstallListener = VoiceModelInstallListener { onVoiceModelInstalled() }
    private val waveform get() = controls.waveform
    private val duration get() = controls.duration
    private val levelLabel get() = controls.levelLabel
    private var lastLevelUpdateAt = 0L
    private var reportedDroppedFrames = 0
    private var recordingStartedAt = 0L
    private val durationTicker = object : Runnable {
        override fun run() {
            if (!recording || !panel.initialized) return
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
    companion object {
        private const val ModelPreparationTimeoutMs = 90_000L
        // G107: the numeric level label updates at most 15 times per second (>=66ms apart).
        private const val LevelLabelIntervalMs = 66L
    }

    private fun clearPendingPartial() {
        renderPartial?.let { if (panel.initialized) transcript.removeCallbacks(it) }
        dictation.pendingPartial = null
    }

    override fun onCreateView() = panel.create(editor, ::onRecordClick, ::cancelDictation)
    override fun onImeUpdate(ime: InputMethodEntry) = panel.onImeUpdate(ime)
    override fun onPunctuationUpdate(mapping: Map<String, String>) = panel.onPunctuationUpdate(mapping)
    override fun onReturnKeyDrawableUpdate(resourceId: Int) = panel.onReturnKeyDrawableUpdate(resourceId)
    override fun onPreeditEmptyStateUpdate(empty: Boolean) = panel.onPreeditEmptyStateUpdate(empty)
    override fun onCandidateUpdate(data: FcitxEvent.CandidateListEvent.Data) = panel.onCandidateUpdate(data)

    private fun clearDraft() {
        dispose()
        completed = ""
        transcript.text = ""
        toolRevision = InputToolPreferences.revision(context, InputToolPreferences.voiceTool(language))
        prepareModel()
    }

    /** Clears the live level readout; called whenever capture stops or the panel resets. */
    private fun resetLevelLabel() {
        lastLevelUpdateAt = 0L
        if (!panel.initialized) return
        levelLabel.text = context.getString(R.string.i18n_input_voice_level, "0")
        levelLabel.visibility = View.INVISIBLE
    }

    private fun retryVoice() {
        if (!current() || loading || recording) return
        panel.hideVoiceRecovery()
        if (VoiceModelPlan.ready(language, model != null)) {
            start()
        } else {
            prepareForRecording()
        }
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

    private fun exitVoice() {
        if (inline) panel.windows.closeInkVoice(this) else modes.returnToMode()
    }

    private fun cancelDictation() {
        if (!active) return
        if (panel.initialized) status.text = context.getString(R.string.i18n_input_voice_cancelled)
        dispose()
        exitVoice()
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
        panel.observeFrame(request)
        return request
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
        panel.hideVoiceRecovery()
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
            panel.showVoiceRecovery(canRetry = false, canCopy = transcript.text.isNotBlank(), kind = VoiceFailureKind.ENGINE)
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
        models.reserve()
        modelPreparationJob = service.lifecycleScope.launch {
            try {
                val source = models.prepare(service, chosenLanguage, ModelPreparationTimeoutMs) {
                    token == modelGeneration && current() && language == chosenLanguage
                } ?: return@launch
                loading = false
                val decoder = pendingDecoder
                if (pending != null && pending === decoder) {
                    pendingDecoder = null
                    if (decoder.attach(SherpaVoiceDecoder(requireNotNull(model)))) request?.modelReady(source)
                } else if (!recording) {
                    request?.modelReady(source)
                    recordButton.isEnabled = true
                    companionArt?.showPhase(ToolPhase.LISTEN_READY)
                    status.text = context.getString(R.string.i18n_input_voice_ready)
                }
                models.preparePunctuation(service, chosenLanguage)
            } catch (e: Throwable) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                if (token == modelGeneration && current()) reportModelFailure(e)
            } finally {
                if (pending != null && pendingDecoder === pending) {
                    closeRecording(discardDraft = true)
                    recordButton.removeCallbacks(finalizeWatchdog)
                }
                if (token == modelGeneration && loading) {
                    loading = false
                    if (panel.initialized) recordButton.isEnabled = true
                }
            }
        }
    }

    private fun reportModelFailure(e: Throwable) {
        loading = false
        recordButton.isEnabled = true
        if (e !is TimeoutCancellationException) recordVoiceFailure("prepare", e)
        val kind = if (e is Exception) VoiceFailurePlan.kindOf(e) else VoiceFailureKind.ENGINE
        status.text = when {
            e is TimeoutCancellationException -> context.getString(R.string.i18n_input_voice_model_timeout)
            e is LinkageError -> context.getString(
                R.string.i18n_input_voice_engine_load_failed, VoiceModelMessage.linkageErrorDetail(e)
            )
            kind != VoiceFailureKind.ENGINE -> context.getString(VoiceFailurePlan.messageRes(kind))
            else -> context.getString(
                R.string.i18n_input_voice_model_failed, e.message ?: if (e is Exception) "" else e.javaClass.simpleName
            )
        }
        panel.showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = kind)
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
        if (!panel.initialized) return
        status.text = context.getString(VoiceFailurePlan.messageRes(VoiceFailureKind.PERMISSION))
        runCatching {
            panel.showVoiceRecovery(canRetry = true, canCopy = false, kind = VoiceFailureKind.PERMISSION)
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
        panel.hideVoiceRecovery()
        reportedDroppedFrames = 0
        val ready = VoiceModelPlan.ready(language, model != null)
        if (!ready && pending == null) {
            prepareForRecording(attempt)
            return
        }
        if (pending == null) attempt.modelReady(VoiceStartupTiming.Source.REUSED)
        closeRecording(keepStartup = true)
        transcript.text = editor.displayTranscript(completed)
        val draft = VoiceRecordingDraft(dictation, language)
        val token = draft.token
        fun valid() = current() && token == generation
        val levelListener: (Float) -> Unit = { level ->
            // G107: both live indicators are limited by their own >=66ms uptimeMillis gate;
            // pushLevel only calls invalidate when its gate opens, so this callback stays cheap
            // even when the recorder pushes a level every few milliseconds.
            if (valid() && recording && panel.initialized) waveform.pushLevel(level)
            val now = android.os.SystemClock.uptimeMillis()
            if (valid() && recording && panel.initialized && now - lastLevelUpdateAt >= LevelLabelIntervalMs) {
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
                val decoder = pending ?: SherpaVoiceDecoder(requireNotNull(model))
                OfflineRecorder(decoder, levelListener, voiceVadFactory()).also { speech = it }
            }
            val render = Runnable { draft.takePreview(current())?.let(editor::showPartial) }
            renderPartial = render
            val listener = object : VoiceResultListener(
                draft, attempt, ::valid, { VoiceQualityPreferences.autoPunctuation(context) },
                ::clearPendingPartial, { transcript.text = editor.displayTranscript(completed) },
                { transcript.postDelayed(render, AdaptiveInputPolicy.partialUpdateMs) }, ::recordVoiceFailure
            ) {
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
                        editor.finalizing = true
                        append(hypothesis.orEmpty())
                        untouched = completed
                        draft.finish {
                            originalTail = it
                            editable = VoiceLanguagePolicy.supportsChineseTerms(language) &&
                                !VoiceRulePunctuator.hasSpokenCommands(it)
                            VoiceFinalText.punctuate(context, language, it, hotwords)
                        }
                        transcript.text = editor.displayTranscript(completed)
                    }
                    reportDroppedFrames()
                    resetRecordUi()
                    panel.hideVoiceRecovery()
                    if (!valid()) {
                        editor.releaseOutput()
                        dictation.discard()
                        clearPendingPartial()
                        transcript.text = ""
                        if (active) {
                            status.text = context.getString(R.string.i18n_input_voice_recording_ended_short)
                            panel.showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank())
                        }
                        return
                    }
                    val recognized = draft.hasNewSpeech()
                    characterRecognitionResult(token, recognized)
                    status.text = if (!recognized) context.getString(R.string.i18n_input_voice_no_speech)
                        else context.getString(R.string.i18n_input_voice_ending_commit)
                    if (!recognized || completed.isBlank()) {
                        editor.releaseOutput()
                    } else if (!editable || originalTail.isBlank()) {
                        editor.insertTranscript()
                    } else {
                        editor.review(token, untouched, originalTail)
                    }
                  } catch (t: Throwable) {
                    // Whatever failed, leave the window usable and show the failure instead of
                    // dying inside the native callback thread.
                    recordVoiceFailure("final", t)
                    if (token != generation) return
                    editor.releaseOutput()
                    runCatching { resetRecordUi(); panel.hideVoiceRecovery() }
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
                        if (error != null) draft.takePreview(stillValid)?.let(editor::showPartial)
                        reportDroppedFrames()
                        closeRecording(discardDraft = !stillValid)
                        if (!stillValid || !active) return
                        val canCopy = transcript.text.isNotBlank()
                        if (kind == null) {
                            status.text = context.getString(R.string.i18n_input_voice_recording_ended_short)
                            panel.showVoiceRecovery(canRetry = true, canCopy = canCopy)
                        } else {
                            status.text = if (kind == VoiceFailureKind.ENGINE) {
                                context.getString(
                                    R.string.i18n_input_voice_fail_engine,
                                    error?.message ?: context.getString(R.string.i18n_input_voice_recognition_failed)
                                )
                            } else context.getString(VoiceFailurePlan.messageRes(kind))
                            panel.showVoiceRecovery(canRetry = true, canCopy = canCopy, kind = kind)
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
            editor.beginOutput()
            recording = true
            if (panel.initialized) {
                waveform.clear()
                lastLevelUpdateAt = 0L
                levelLabel.text = context.getString(R.string.i18n_input_voice_level, "0")
                levelLabel.visibility = View.VISIBLE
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
                panel.showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank(), kind = VoiceFailureKind.ENGINE)
            }.onFailure { recordVoiceFailure("start-recovery", it) }
        }
    }

    private fun stopIndicators() {
        if (panel.initialized) {
            recordButton.removeCallbacks(recordingLimit)
            recordButton.removeCallbacks(finalizeWatchdog)
            duration.removeCallbacks(durationTicker)
            duration.text = "00:00"
            waveform.clear()
        }
        resetLevelLabel()
    }

    private fun restoreRecordButton() {
        if (!panel.initialized) return
        recordButton.text = context.getString(R.string.i18n_input_voice_record)
        recordButton.contentDescription = context.getString(R.string.i18n_input_voice_record_desc)
        recordButton.isEnabled = !loading
        recordButton.visibility = View.VISIBLE
    }

    private fun resetRecordUi() {
        if (!panel.initialized) return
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
        editor.releaseOutput()
        companionArt?.showPhase(null)
        autoStart.cancel(); insertionGuard.cancel()
        if (discardDraft) dictation.discard() else dictation.invalidate()
        clearPendingPartial()
        renderPartial = null
        editor.cancelCorrections()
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
            editor.normalizeTerms()
        }
        SharedCharacterScenes.toolActivity(characterOwner, CharacterScenePolicy.Activity.NONE)
        restoreRecordButton()
    }

    private fun dispose(keepWarm: Boolean = false) {
        panel.resetKeyboard()
        vocabularyJob?.cancel(); vocabularyJob = null
        modelGeneration++; modelPreparationJob?.cancel(); modelPreparationJob = null
        closeRecording(discardDraft = true, onReleased = models.detach(service, keepWarm))
        if (panel.initialized) transcript.text = ""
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
                if (panel.initialized) {
                    status.text = context.getString(
                        R.string.i18n_input_voice_engine_load_failed,
                        VoiceEngineReport.describe(t)
                    )
                    panel.showVoiceRecovery(canRetry = false, canCopy = false, kind = VoiceFailureKind.ENGINE)
                }
            }
        }
    }

    private fun attachPanel() {
        if(!toolEnabled()) { exitVoice();return }
        toolRevision=InputToolPreferences.revision(context,InputToolPreferences.voiceTool(language))
        active = true; connection = service.currentInputConnection; inputSession = service.inputSessionId
        panel.panelDrawn = false
        val request = beginStartup()
        characterOwner = org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.openTool()
        InputToolPreferences.preferences(context).registerOnSharedPreferenceChangeListener(toolListener)
        VoiceModelEvents.addListener(modelInstallListener)
        panel.attachKeyboard()
        if (service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            prepareForRecording(request)
        }
        else {
            status.text = context.getString(VoiceFailurePlan.messageRes(VoiceFailureKind.PERMISSION))
            recordButton.isEnabled = true
            panel.showVoiceRecovery(canRetry = true, canCopy = false, kind = VoiceFailureKind.PERMISSION)
        }
    }

    override fun onDetached() {
        panel.releaseCandidateBar()
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterOwner); characterOwner = 0L
        panel.clearCandidates()
        InputToolPreferences.preferences(context).unregisterOnSharedPreferenceChangeListener(toolListener)
        VoiceModelEvents.removeListener(modelInstallListener)
        toolHandler.removeCallbacksAndMessages(null)
        panel.releaseKeyboard()
        panel.popup.dismissAll();active = false; connection = null
        runCatching { dispose(keepWarm = !loading && !modelRefreshPending) }.onFailure { recordVoiceFailure("detach", it) }
        completed = ""; transcript.text = "" }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        org.fcitx.fcitx5.android.data.theme.SharedCharacterScenes.close(characterOwner); characterOwner = 0L
        panel.clearCandidates()
        active = false; connection = null
        runCatching { dispose() }.onFailure { recordVoiceFailure("start-input", it) }
        completed = ""; transcript.text = ""
        VoiceModelEvents.removeListener(modelInstallListener)
    }

    override fun onCreateBarExtension(): View? = null
}
