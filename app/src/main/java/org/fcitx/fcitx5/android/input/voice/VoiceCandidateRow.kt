/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.R
import android.widget.LinearLayout
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.data.theme.Theme
import com.google.android.material.button.MaterialButton
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.input.FcitxInputMethodService

/** Fallback when the horizontal candidate view cannot be borrowed by dictation. */
internal class VoiceCandidateRow(
    private val service: FcitxInputMethodService,
    private val row: () -> LinearLayout,
    private val preeditState: PreeditEmptyStateComponent,
    private val pinyinCandidates: VoicePinyinCandidates,
    private val insertionGuard: VoiceInsertGuard,
    private val current: () -> Boolean,
    private val clearCandidates: () -> Unit,
    private val setCandidateRowVisible: (Boolean) -> Unit,
    private val theme: Theme,
    private val button: (String, () -> Unit) -> MaterialButton,
) {
    private val candidateRow get() = row()
    private val context get() = candidateRow.context
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    fun load(token: Long, data: FcitxEvent.CandidateListEvent.Data) {
        // Read candidates and their query together. Event delivery can lag behind native keys.
        service.lifecycleScope.launch {
            try {
                val snapshot = OrderedInput.await<org.fcitx.fcitx5.android.core.FcitxAPI, Triple<Array<String>, String, String>?>(service::postFcitxJob) {
                    if (!current() || !pinyinCandidates.isCurrent(token)) null
                    else {
                        val client = clientPreeditCached.toString()
                        val panel = inputPanelCached.preedit.toString()
                        if (client.isEmpty() && panel.isEmpty()) null
                        else {
                            val values = getCandidates(0, data.candidates.size.coerceIn(16, 64))
                            if (client != clientPreeditCached.toString() || panel != inputPanelCached.preedit.toString()) null
                            else Triple(values, client, panel)
                        }
                    }
                }
                if (snapshot != null && current() && pinyinCandidates.isCurrent(token) && !preeditState.isEmpty) {
                    val actualToken = pinyinCandidates.update(false, snapshot.first)
                    val total = if (snapshot.first.contentEquals(data.candidates)) data.total else -1
                    renderCandidates(actualToken, snapshot.first, 0, total, snapshot.second, snapshot.third)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (current() && pinyinCandidates.isCurrent(token)) clearCandidates() }
        }
    }

    private fun renderCandidates(token: Long, values: Array<String>, offset: Int, total: Int, expectedClient: String, expectedPanel: String) {
        values.forEachIndexed { localIndex, value ->
            val index = offset + localIndex
            val item = CandidateItemUi(context, theme)
            item.text.text = value
            item.root.setPadding(dp(8), 0, dp(8), 0)
            item.root.contentDescription = context.getString(R.string.i18n_input_voice_pinyin_candidate, value)
            item.root.setOnClickListener {
                org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(it)
                if (current() && !insertionGuard.busy() && pinyinCandidates.accepts(token, index, value)) {
                    service.postFcitxJob {
                        // Native keys may already be queued ahead of this tap. Verify against
                        // the current engine, not only the last rendered row.
                        if (current() && !insertionGuard.busy() &&
                            pinyinCandidates.accepts(token, index, value) &&
                            clientPreeditCached.toString() == expectedClient && inputPanelCached.preedit.toString() == expectedPanel &&
                            (clientPreeditCached.isNotEmpty() || inputPanelCached.preedit.isNotEmpty()) &&
                            getCandidates(index, 1).firstOrNull() == value &&
                            current() && !insertionGuard.busy() &&
                            pinyinCandidates.accepts(token, index, value))
                            selectCandidateIfMatches(index, value, expectedClient, expectedPanel)
                    }
                }
            }
            candidateRow.addView(item.root, LinearLayout.LayoutParams(-2, dp(48)))
        }
        setCandidateRowVisible(candidateRow.childCount > 0)
        val next = offset + values.size
        if (values.isEmpty() || total >= 0 && next >= total) return
        val more = button(context.getString(R.string.i18n_input_voice_more_candidates), {}).apply { CandidateTypography.apply(this) }
        more.contentDescription = context.getString(R.string.i18n_input_voice_load_more_candidates)
        more.setOnClickListener {
            if (current() && !insertionGuard.busy() && pinyinCandidates.isCurrent(token) && more.isEnabled) {
                more.isEnabled = false
                service.lifecycleScope.launch {
                    try {
                        val page = OrderedInput.await<org.fcitx.fcitx5.android.core.FcitxAPI, Array<String>>(service::postFcitxJob) {
                            if (!current() || !pinyinCandidates.isCurrent(token) ||
                                clientPreeditCached.toString() != expectedClient || inputPanelCached.preedit.toString() != expectedPanel) emptyArray()
                            else getCandidates(next, 32).takeIf {
                                clientPreeditCached.toString() == expectedClient && inputPanelCached.preedit.toString() == expectedPanel
                            } ?: emptyArray()
                        }
                        if (current() && pinyinCandidates.append(token, next, page)) {
                            candidateRow.removeView(more)
                            renderCandidates(token, page, next, total, expectedClient, expectedPanel)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { if (current() && pinyinCandidates.isCurrent(token)) more.isEnabled = true }
                }
            }
        }
        candidateRow.addView(more, LinearLayout.LayoutParams(-2, dp(48)))
        setCandidateRowVisible(true)
    }
}
