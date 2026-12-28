// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.learning

import org.fcitx.fcitx5.android.data.learning.AndroidLearningEvidenceStorage
import org.fcitx.fcitx5.android.data.learning.CorrectionLearning
import org.fcitx.fcitx5.android.data.learning.CorrectionLearningFile
import org.fcitx.fcitx5.android.data.learning.FixedPhraseRevision
import org.fcitx.fcitx5.android.data.learning.LearningEvidenceStorage

import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.input.FcitxInputMethodService

/** Private exact editor evidence; withdraws only bound native learning receipts, never editor text or candidate order. */
internal class LearningEvidenceObserver(private val service: FcitxInputMethodService,
    private val storage: LearningEvidenceStorage = AndroidLearningEvidenceStorage) {
    private var statistics = CorrectionLearning()
    private val statusOwner = LearningEvidenceStatus.attach()
    private var stateReady = false
    private var loadFailed = false
    private var nextLoadAttempt = 0L
    private var nextProtectionAttempt = 0L
    private var nextSaveAttempt = 0L
    private var saveDeferred = false
    private var withdrawal: Job? = null
    private var nativePaused = false
    private var stateLoad: Job? = null
    private var saved: CorrectionLearningFile.Session? = null
    private var saveJob: Job? = null
    private val flush = Channel<Unit>(Channel.CONFLATED)
    private var fixedWords: Set<String>? = null
    private var fixedRevision = -1L
    private var requestedRevision = -1L
    private var fixedLoad: Job? = null
    private var session = 0L
    private var pinyin = false
    private var query: String? = null
    private var candidates = emptySet<String>()
    private var insideNative = false
    private var sessionOpen = false

    private fun permitted(): Boolean {
        val info = service.currentInputEditorInfo ?: return false
        val type = info.inputType
        val variation = type and InputType.TYPE_MASK_VARIATION
        return sessionOpen && service.currentInputConnection != null &&
            type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
            variation in setOf(InputType.TYPE_TEXT_VARIATION_NORMAL, InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
                InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE) &&
            type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0 &&
            info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
    }
    fun startSession() {
        discardRevokedState()
        endSession()
        sessionOpen = true
        nativePaused = false
        if (!stateReady && stateLoad?.isActive != true && SystemClock.elapsedRealtime() >= nextLoadAttempt) {
            stateLoad = service.lifecycleScope.launch {
                try {
                    val loaded = storage.load()
                    saved = loaded; statistics = loaded.model; stateReady = true; loadFailed = false
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    // No RAM learning before initial validation: a later retry cannot discard unseen records.
                    saved = null; loadFailed = true; nextLoadAttempt = SystemClock.elapsedRealtime() + 30_000
                } finally { stateLoad = null; publishStatus() }
            }
        }
        refreshProtection()
        publishStatus()
    }
    private fun refreshProtection() {
        if (!permitted()) return
        val revision = FixedPhraseRevision.APP.readableRevision()
        if (revision < 0) {
            fixedWords = null; fixedRevision = -1; statistics.resetSession(); return
        }
        if (requestedRevision == revision && ((fixedWords != null && fixedRevision == revision) ||
            fixedLoad?.isActive == true || SystemClock.elapsedRealtime() < nextProtectionAttempt)) return
        fixedLoad?.cancel(); fixedWords = null; fixedRevision = -1; requestedRevision = revision
        val owner = session
        val connection = service.currentInputConnection
        fixedLoad = service.lifecycleScope.launch {
            val protected = try { withContext(Dispatchers.IO) { service.correctionProtectedExpressions() } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            if (owner == session && connection === service.currentInputConnection && permitted() &&
                revision == FixedPhraseRevision.APP.readableRevision()) {
                fixedWords = protected; fixedRevision = if (protected != null) revision else -1
                nextProtectionAttempt = if (protected == null) SystemClock.elapsedRealtime() + 2000 else 0
            }
        }
    }
    private fun freshProtection() = fixedRevision >= 0 && fixedRevision == FixedPhraseRevision.APP.readableRevision()
    fun endSession() {
        requestSave(true)
        sessionOpen = false
        session++; query = null; candidates = emptySet(); fixedWords = null
        fixedRevision = -1; requestedRevision = -1; fixedLoad?.cancel(); fixedLoad = null
        nextProtectionAttempt = 0
        statistics.resetSession()
        publishStatus()
    }
    private fun requestSave(immediate: Boolean = false) {
        discardRevokedState()
        val handle = saved ?: return
        if (!handle.dirty() || SystemClock.elapsedRealtime() < nextSaveAttempt) return
        saveDeferred = false
        // A waiting writer may finish inline in trySend. It already owns the flush
        // and the hand-off to newer changes, even if it clears saveJob before we resume.
        val writerActive = saveJob?.isActive == true
        if (immediate) flush.trySend(Unit)
        if (writerActive) return
        saveJob = service.lifecycleScope.launch {
            try {
                // One timer only while dirty. Session end requests an immediate flush; idle state has no worker.
                withTimeoutOrNull(30_000) { flush.receive() }
                withContext(NonCancellable) { storage.save(handle) }
            } catch (e: CancellationException) { throw e }
            catch (_: CorrectionLearningFile.RetryableGateException) {
                if (saved === handle && handle.isCurrent) {
                    saveDeferred = true; nextSaveAttempt = SystemClock.elapsedRealtime() + 2000
                }
            }
            catch (_: Exception) {
                if (!handle.isCurrent) discardRevokedState() else saved = null
            } // Do not retry an unknown disk state every keystroke.
            finally {
                saveJob = null
                publishStatus()
                // Restore can replace the owner while this IO waits. Hand off to the current
                // dirty owner too, so its first change never depends on another keystroke.
                if (!saveDeferred && saved?.dirty() == true && service.lifecycleScope.isActive) requestSave()
            }
        }
    }
    fun onEvent(event: FcitxEvent<*>) {
        discardRevokedState()
        refreshProtection()
        when (event) {
            is FcitxEvent.IMChangeEvent -> {
                pinyin = event.data.uniqueName == "pinyin"
                query = null; candidates = emptySet(); statistics.resetSession()
            }
            is FcitxEvent.StatusAreaEvent -> {
                val enabled = event.data.im.uniqueName == "pinyin"
                if (pinyin != enabled) { query = null; candidates = emptySet(); statistics.resetSession() }
                pinyin = enabled
            }
            is FcitxEvent.InputPanelEvent -> {
                val raw = event.data.preedit.toString()
                val next = if (raw.isNotEmpty() && raw.length <= 96 && raw.all { it in 'a'..'z' || it == ' ' || it == '\'' })
                    raw.replace(" ", "").replace("'", "").takeIf { it.length in 1..64 } else null
                if (query != next) candidates = emptySet()
                query = next
                if (next == null) requestWithdrawal()
            }
            is FcitxEvent.CandidateListEvent -> candidates = event.data.candidates.take(16).toSet()
            // Physical keyboard paging has a different native index contract: do not infer candidate identity.
            is FcitxEvent.PagedCandidateEvent -> { query = null; candidates = emptySet() }
            else -> Unit
        }
    }
    fun nativeCommit(text: String, cursor: Int, metadata: Array<String>? = null, commit: () -> Unit) {
        discardRevokedState()
        val protected = fixedWords
        val receipt = metadata?.takeIf { it.size == 4 && it[2].matches(Regex("[a-z]{1,64}")) && it[3] == text }
            ?.let { runCatching { CorrectionLearning.NativeReceipt(it[0], it[1].toLong()) }.getOrNull() }
        val key = if (receipt != null) metadata!![2] else query
        val owner = session
        val connection = service.currentInputConnection
        val eligible = stateReady && pinyin && permitted() && freshProtection() && protected != null && key != null &&
            (receipt != null || text in candidates) && (cursor == -1 || cursor == text.length)
        val before = if (eligible) service.learningEvidenceSnapshot(true) else null
        try { insideNative = true; commit() }
        finally { insideNative = false; query = null; candidates = emptySet() }
        discardRevokedState()
        if (stateReady && before != null && owner == session && connection === service.currentInputConnection && permitted() && freshProtection()) {
            val after = service.learningEvidenceSnapshot(false)
            statistics.committed(key, text, before, after, SystemClock.elapsedRealtime(), protected, receipt)
            requestWithdrawal()
            requestSave()
            publishStatus()
        } else statistics.resetSession()
    }
    private fun requestWithdrawal() {
        if (!stateReady || nativePaused || withdrawal?.isActive == true || !pinyin || !permitted() || !freshProtection()) return
        val protected = fixedWords ?: return
        val revision = fixedRevision
        val model = statistics
        val requests = model.pendingNativeWithdrawals(protected)
        if (requests.isEmpty()) return
        withdrawal = service.lifecycleScope.launch {
            try {
                for ((epoch, batch) in requests) {
                    if (model !== statistics || saved?.isCurrent == false || !freshProtection() || revision != fixedRevision) break
                    suspend fun resolve(ids: List<Long>): Int = service.withdrawNativeLearning(epoch, ids.toLongArray(), revision)
                    fun acknowledge(ids: List<Long>, result: Int) {
                        if (model !== statistics || saved?.isCurrent == false) return
                        when (result) {
                            1 -> model.acknowledgeNativeWithdrawals(epoch, ids, CorrectionLearning.WithdrawalOutcome.APPLIED)
                            3 -> model.acknowledgeNativeWithdrawals(epoch, ids, CorrectionLearning.WithdrawalOutcome.UNAVAILABLE)
                            -1, -2 -> nativePaused = true
                        }
                    }
                    val result = resolve(batch)
                    // Expired compacted IDs must not prevent valid recent IDs in the same epoch.
                    if (result == 3 && batch.size > 1) {
                        for (id in batch) {
                            if (nativePaused || !freshProtection() || revision != fixedRevision) break
                            val single = listOf(id)
                            acknowledge(single, resolve(single))
                        }
                    } else acknowledge(batch, result)
                    if (result == 0 || result == 2 || nativePaused) break // Retry only on a later idle event/session.
                }
                requestSave(true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { nativePaused = true }
            finally { withdrawal = null; publishStatus() }
        }
    }
    fun directCommit() { if (!insideNative) statistics.resetSession() }
    private fun publishStatus() {
        val persistence = when {
            !stateReady && loadFailed -> LearningEvidenceStatus.Persistence.PAUSED
            !stateReady -> LearningEvidenceStatus.Persistence.LOADING
            saved == null -> LearningEvidenceStatus.Persistence.MEMORY_ONLY
            saveDeferred -> LearningEvidenceStatus.Persistence.WAITING_RESTORE
            else -> LearningEvidenceStatus.Persistence.LOCAL
        }
        LearningEvidenceStatus.publish(statusOwner, statistics, persistence, saved?.dirty() == true, sessionOpen, nativePaused)
    }
    fun editorChanged() {
        discardRevokedState()
        if (!permitted() || !freshProtection()) { statistics.resetSession(); return }
        // A composing or partial extraction is not proof of deletion. The next commit is independently checked.
        service.learningEvidenceSnapshot(false)?.let { statistics.editorChanged(it, SystemClock.elapsedRealtime()) }
    }
    private fun discardRevokedState() {
        if (saved?.isCurrent == false) {
            saved = null; statistics.resetSession(); statistics = CorrectionLearning()
            nativePaused = false
            stateReady = false; loadFailed = false; nextLoadAttempt = 0
            saveDeferred = false; nextSaveAttempt = 0
        }
    }
}
