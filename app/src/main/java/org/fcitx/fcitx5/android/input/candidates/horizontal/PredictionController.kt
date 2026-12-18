/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal
import org.fcitx.fcitx5.android.data.ranking.PredictionOptions
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.lm.WordBigramProvider
import org.fcitx.fcitx5.android.input.preedit.PreeditComponent
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.input.candidates.EnglishHabit
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.mechdancer.dependency.manager.must

internal class PredictionController(private val host: Host) {
    interface Host {
        val context: Context
        val englishMode: Boolean
        val panelPreedit: String
        val preeditComponent: PreeditComponent
        val view: RecyclerView
        val service: FcitxInputMethodService
        fun t9EnglishActive(): Boolean
        fun passwordFieldNow(): Boolean
        fun requestRender()
    }

    /** 九键与 26 键提交后的联想（最多 3 个），仅在 preedit 为空时显示。 */
    var predictionWords: List<String> = emptyList()
    internal fun hasPredictionWords() = predictionWords.isNotEmpty()
    private val predictionPos by lazy {
        runCatching { org.fcitx.fcitx5.android.data.ranking.JiebaPos.load { host.context.assets.open(it) } }
            .getOrDefault(org.fcitx.fcitx5.android.data.ranking.JiebaPos.EMPTY)
    }
    val predictionWindow = PredictionWindow()
    var predictionOptions: PredictionOptions? = null
    private val predictionRequestEpoch = java.util.concurrent.atomic.AtomicLong()
    private var predictionJob: Job? = null
    private var predictionExpiry: Runnable? = null
    var emojiExpiry: Runnable? = null
    data class PendingPrediction(
        val word: String, val owner: Long, val movement: Long, val connection: android.view.inputmethod.InputConnection,
        val preedit: String, val started: Long, val english: Boolean,
    )
    var pendingPrediction: PendingPrediction? = null

    private fun currentPredictionOptions(): PredictionOptions? {
        if (host.englishMode && !EnglishHabit.permitted(true, true, host.service.currentInputEditorInfo?.inputType)) return null
        if (host.t9EnglishActive() || !host.service.isInputViewShown || !host.view.isAttachedToWindow ||
            !PasswordFieldPolicy.allowsLearning(host.service.currentInputEditorInfo)) return null
        return runCatching { NineKeyPrefs.predictionOptions(host.context) }.getOrNull()?.takeIf { it.enabled }
    }

    fun predictionAllowed(): Boolean =
        predictionOptions != null && predictionOptions == currentPredictionOptions()

    /** Cancel even an in-flight prediction before a new key reaches native code.
     * A late response for the previous commit must not replace the idle toolbar. */
    internal fun onTypingKey(typed: String?) {
        val key = typed?.singleOrNull()?.takeIf {
            it in 'a'..'z' && !host.englishMode && !host.t9EnglishActive() &&
                (host.panelPreedit.isEmpty() || host.preeditComponent.awaitingTypedKeys) && !host.passwordFieldNow() && host.service.isInputViewShown &&
                host.service.currentInputConnection != null && host.service.currentInputEditorInfo != null
        }
        host.preeditComponent.previewTypedKey(key)
        if (predictionOptions == null && predictionWords.isEmpty()) return
        val visible = predictionWords.isNotEmpty()
        clearPrediction()
        if (visible) host.requestRender()
    }

    fun hasLocalInput() = NineKeyLocalCandidates.preedit() != null ||
        NineKeyLocalCandidates.hasLocalChips() || NineKeyLocalCandidates.placeholder() != null

    fun clearPrediction() {
        predictionRequestEpoch.incrementAndGet()
        pendingPrediction = null
        predictionJob?.cancel()
        predictionJob = null
        predictionExpiry?.let { host.view.removeCallbacks(it) }
        predictionExpiry = null
        predictionWindow.cancel()
        predictionOptions = null
        predictionWords = emptyList()
    }

    fun clearEmojiExpiry() {
        emojiExpiry?.let { host.view.removeCallbacks(it) }
        emojiExpiry = null
    }

    /** Called only for a confirmed host write. Partial commits and non-word edits revoke the old row. */
    internal fun onHostCommit(committed: String) {
        host.preeditComponent.clearPendingKeys()
        val hadWords = predictionWords.isNotEmpty()
        clearPrediction()
        if (hadWords) host.requestRender()
        val english = host.englishMode
        if (english) {
            if (committed != " " && (committed.length !in 1..32 ||
                committed.trim().any { !it.isLetter() && it != '\'' })) return
        } else if (committed.length !in 1..4 || committed.any { it !in '\u4e00'..'\u9fff' }) return
        if (!english && PredictionOptions.restoreToolbar(committed)) return
        val options = currentPredictionOptions() ?: return
        predictionOptions = options
        val owner = host.service.inputSessionId
        val connection = host.service.currentInputConnection
        val expectedPreedit = host.panelPreedit
        if (connection == null) return
        val started = android.os.SystemClock.elapsedRealtime()
        val movement = host.service.directEditGeneration
        val requestEpoch = predictionRequestEpoch.incrementAndGet()
        host.view.post {
            if (requestEpoch != predictionRequestEpoch.get() || owner != host.service.inputSessionId ||
                connection !== host.service.currentInputConnection ||
                movement != host.service.directEditGeneration ||
                !predictionAllowed() || hasLocalInput() || (host.panelPreedit.isNotEmpty() && host.panelPreedit != expectedPreedit)
            ) return@post
            if (english != host.englishMode) return@post
            val word = if (english) {
                if (!options.next) return@post
                val before = host.service.readEnglishHabitContext() ?: return@post
                if (!before.endsWith(committed, ignoreCase = true)) return@post
                ContextOffers.predictionContext(before) ?: return@post
            } else committed
            pendingPrediction = PendingPrediction(word, owner, movement, connection, expectedPreedit, started, english)
            if (host.panelPreedit.isEmpty()) startPendingPrediction()
        }
    }

    fun startPendingPrediction() {
        val pending = pendingPrediction ?: return
        pendingPrediction = null
        val nowBeforeQuery = android.os.SystemClock.elapsedRealtime()
        if (!predictionAllowed() || pending.owner != host.service.inputSessionId ||
            pending.movement != host.service.directEditGeneration ||
            pending.connection !== host.service.currentInputConnection || host.panelPreedit.isNotEmpty() ||
            nowBeforeQuery < pending.started || nowBeforeQuery - pending.started >= PredictionWindow.LIFETIME_MS
        ) return
        val options = predictionOptions ?: return
        val ticket = predictionWindow.begin(pending.owner, pending.movement, pending.connection, pending.started)
        predictionJob = host.service.lifecycleScope.launch {
            val words = withContext(Dispatchers.IO) {
                if (pending.english) {
                    val previous = pending.word.trimEnd().substringAfterLast(' ')
                    val next = org.fcitx.fcitx5.android.data.lm.EnglishBigram.following(previous)
                    return@withContext ContextOffers.next(pending.word, next).filterNot(HiddenCandidates::isHidden)
                }
                if (PredictionOptions.finishesRepeat(pending.word) {
                        runCatching { pending.connection.getTextBeforeCursor(2, 0) }.getOrNull()
                    }) return@withContext emptyList()
                val predicted = if (!options.next || WordBigramProvider.get()?.isLoaded != true) emptyList()
                else runCatching {
                    WordBigramProvider.openIndependent(host.context).use { table ->
                        table.successors(pending.word, 6).map { it.first }
                            .filter { it.length in 1..4 && it.any { c -> c in '\u4e00'..'\u9fff' } }
                            .distinct().take(3)
                    }
                }.getOrDefault(emptyList())
                options.words(pending.word, predicted, if (options.typed) predictionPos else null,
                    options.typed && InputToolPreferences.emojiRecommendEnabled(host.context))
                    .filterNot(HiddenCandidates::isHidden)
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (host.panelPreedit.isNotEmpty() || hasLocalInput() || !predictionWindow.complete(
                    ticket, host.service.inputSessionId, host.service.directEditGeneration, host.service.currentInputConnection, now, predictionAllowed(), words
                )) return@launch
            predictionWords = predictionWindow.current(host.service.inputSessionId, host.service.directEditGeneration, host.service.currentInputConnection, now, true)
            host.requestRender()
            val expiry = Runnable {
                predictionWords = predictionWindow.current(
                    host.service.inputSessionId, host.service.directEditGeneration, host.service.currentInputConnection,
                    android.os.SystemClock.elapsedRealtime(), predictionAllowed()
                )
                host.requestRender()
            }
            predictionExpiry = expiry
            host.view.postDelayed(expiry, (PredictionWindow.LIFETIME_MS - (now - pending.started)).coerceAtLeast(0L))
        }
    }
}
