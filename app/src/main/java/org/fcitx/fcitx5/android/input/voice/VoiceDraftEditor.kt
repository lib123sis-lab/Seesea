/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.prefs.VoiceQualityPreferences
import org.fcitx.fcitx5.android.data.theme.ToolPhase

import org.fcitx.fcitx5.android.data.clipboard.ClipboardGuard
import org.fcitx.fcitx5.android.R
import android.text.TextUtils
import android.text.Editable
import android.view.View
import android.widget.TextView
import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException


/** Owns the live editor span, pending corrections and exactly-once insertion of a draft. */
internal class VoiceDraftEditor(
    private val panel: VoiceWindowPanel,
    private val language: String,
    private val dictation: VoiceDictationSession,
    private val current: () -> Boolean,
    private val isRecording: () -> Boolean,
    private val keepCapturePermission: () -> Boolean,
    private val exitVoice: () -> Unit,
    private val clearDraft: () -> Unit,
    private val vocabulary: () -> List<String>,
    private val recordVoiceFailure: (String, Throwable) -> Unit,
) {
    private val service get() = panel.service
    private val context get() = panel.context
    private val transcript get() = panel.controls.transcript
    private val status get() = panel.controls.status
    private val recording get() = isRecording()
    private val generation get() = dictation.generation
    private val insertionGuard get() = panel.insertionGuard
    private val dismissChoices get() = panel.dismissChoices
    private var uncorrectedDraft: String? = null
    private var termJob: Job? = null
    private var reviewJob: Job? = null
    private var completed by dictation::completed
    private var captureRevision = -1L
    var live: org.fcitx.fcitx5.android.input.LiveEditorOutput? = null
        private set
    var finalizing = false

    fun beginOutput() {
        captureRevision = service.directEditGeneration
        live = service.startVoiceOutput()
    }

    fun preview(s: CharSequence?) {
        if (recording && !finalizing && !s.isNullOrBlank()) live?.preview(s.toString())
    }

    fun cancelCorrections() {
        termJob?.cancel()
        termJob = null
        uncorrectedDraft = null
    }

    fun releaseOutput() {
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

    // Preserve the decoder text for punctuation and term matching. The displayed
    // transcript is also the source for the live editor preview and final insertion.
    fun displayTranscript(raw: String) =
        if (VoiceLanguagePolicy.supportsChineseTerms(language)) NineKeyScript.output(context, raw) else raw

    fun showPartial(raw: String) {
        val display = displayTranscript(raw)
        // Updating an identical string would also rewrite the host's composing span.
        val text = transcript.text
        if (TextUtils.equals(text, display)) return
        if (text is Editable) {
            val start = VoiceDictationSession.stablePrefix(text, display)
            text.replace(start, text.length, display, start, display.length)
        } else transcript.setText(display, TextView.BufferType.EDITABLE)
    }

    private fun copy(text: CharSequence) {
        val label = context.getString(R.string.i18n_input_voice_draft_clip)
        ClipboardGuard.setPrimaryClip(context, android.content.ClipData.newPlainText(label, text))
    }

    fun copyVoiceDraft() {
        val text = transcript.text.toString()
        if (text.isBlank()) return
        runCatching { copy(text) }
        status.text = context.getString(R.string.i18n_input_voice_draft_copied)
    }

    fun showTranscriptOptions(anchor: View) {
        org.fcitx.fcitx5.android.ui.common.glassPopup(panel.materialContext, anchor).apply {
            fun action(label: Int, perform: () -> Unit) {
                menu.add(context.getString(label)).setOnMenuItemClickListener {
                    if (current()) perform()
                    true
                }
            }
            action(R.string.i18n_input_voice_clear_draft) {
                clearDraft()
                uncorrectedDraft = null
            }
            if (!recording && transcript.text.isNotBlank()) {
                action(R.string.i18n_input_voice_copy_draft) { copy(transcript.text) }
                action(R.string.i18n_input_voice_insert_draft, ::insertTranscript)
                if (uncorrectedDraft != null) action(R.string.i18n_input_voice_restore_recognition) {
                    uncorrectedDraft?.let {
                        completed = it
                        transcript.text = displayTranscript(it)
                    }
                    uncorrectedDraft = null
                }
            }
            show()
        }
    }

    fun review(token: Long, untouched: String, originalTail: String) {
        val baseline = completed
        val displayed = transcript.text.toString()
        val prefix = untouched.dropLast(originalTail.length)
        val punctuation = VoiceQualityPreferences.autoPunctuation(context)
        fun stillEditing() = current() && token == generation && !recording && finalizing &&
            completed == baseline && transcript.text.toString() == displayed &&
            keepCapturePermission()
        // Offer the complete original in the owned composing span while the optional
        // revision runs. A keystroke during review accepts this preview exactly once.
        if (!stillEditing()) return
        reviewJob?.cancel()
        if (panel.preeditState.isEmpty) live?.preview(displayed)
        reviewJob = service.lifecycleScope.launch {
            val revised = withContext(Dispatchers.Default) {
                runCatching { SpeechEditor.draft(originalTail, punctuation) }
                    .getOrDefault(originalTail)
            }
            if (!stillEditing()) return@launch
            if (live?.interrupted == true || (live == null && captureRevision != service.directEditGeneration)) {
                releaseOutput()
                panel.showVoiceRecovery(canRetry = false, canCopy = transcript.text.isNotBlank())
                return@launch
            }
            if (revised == originalTail) {
                insertTranscript()
                return@launch
            }
            val suggestion = runCatching {
                val formatted = if ('\n' in revised) {
                    VoiceHotwordNormalizer.normalize(revised, vocabulary())
                } else VoiceFinalText.punctuate(context, language, revised, vocabulary())
                prefix + formatted
            }.getOrDefault(baseline)
            try {
                reviewOrInsert(baseline, suggestion)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                recordVoiceFailure("review", e)
                releaseOutput()
                panel.showVoiceRecovery(canRetry = true, canCopy = transcript.text.isNotBlank())
            }
        }
    }

    private fun reviewOrInsert(original: String, revised: String) {
        val source = displayTranscript(original)
        val suggestion = displayTranscript(revised)
        if (!SpeechEditor.needsChoice(source, suggestion)) {
            insertTranscript()
            return
        }
        val token = generation
        fun valid() = token == generation && current() && !recording && finalizing &&
            dismissChoices != null && keepCapturePermission()
        fun select(text: String) {
            if (!valid()) return
            completed = if (text == source) original else revised
            transcript.text = text
            live?.preview(text)
        }
        panel.showChoices(source, suggestion, ::select) {
            if (valid()) {
                dismissChoices?.invoke()
                insertTranscript()
            }
        }
    }

    // Finish the owned span synchronously, before the next key enters the engine queue.
    fun resumeTyping(): Boolean {
        if (dismissChoices == null && !(finalizing && reviewJob?.isActive == true)) return true
        if (!current() || !keepCapturePermission() || !panel.preeditState.isEmpty) return false
        val value = transcript.text.toString()
        val output = live
        val accepted = runCatching {
            dictation.commit(generation, current(), recording, value) { final ->
                if (output != null) check(output.finish(final)) else {
                    check(captureRevision == service.directEditGeneration)
                    service.commitText(final)
                }
            }
        }.getOrDefault(false)
        releaseOutput()
        if (!accepted) {
            status.text = context.getString(R.string.i18n_input_voice_draft_kept)
            panel.showVoiceRecovery(canRetry = false, canCopy = true)
            return false
        }
        transcript.text = ""
        return true
    }

    fun insertTranscript() {
        if(recording) { status.text=context.getString(R.string.i18n_input_voice_stop_before_confirm);return }
        if(!current() || transcript.text.isBlank())return
        val ticket=insertionGuard.begin(); if(ticket==0L)return
        // An explicit insertion from the overflow menu also supersedes a pending review.
        reviewJob?.cancel()
        reviewJob = null
        panel.popup.dismissAll()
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
                            delay(16)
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
                            panel.controls.companionArt.showPhase(ToolPhase.READY)
                            transcript.text = ""
                        }
                    }
                }
                if (current() && token == generation && !recording && transcript.text.isBlank()) {
                    exitVoice()
                }
            } catch (e: TimeoutCancellationException) {
                if (current() && token == generation) {
                    status.text=context.getString(R.string.i18n_input_voice_engine_busy)
                    panel.showVoiceRecovery(canRetry = false, canCopy = transcript.text.isNotBlank())
                }
            }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                if (current() && token==generation) {
                    status.text=e.message ?: context.getString(R.string.i18n_input_voice_insert_failed)
                    panel.showVoiceRecovery(canRetry = false, canCopy = transcript.text.isNotBlank())
                }
            }
            finally { insertionGuard.complete(ticket) }
        }
    }

    fun normalizeTerms() {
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
}
