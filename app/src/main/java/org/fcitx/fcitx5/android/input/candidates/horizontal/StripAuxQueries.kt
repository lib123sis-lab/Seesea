// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.core.candidates.CandidateKind
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.prefs.CandidateEnhancements
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.bar.UnifiedChipMapping
import org.fcitx.fcitx5.android.input.candidates.UnifiedCandidateSource
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker

internal class AuxQueryGate {
    class Ticket(val session: Long, val prefix: String)
    private var active: Ticket? = null

    fun begin(session: Long, prefix: String): Ticket? {
        if (active?.let { it.session == session && it.prefix == prefix } == true) return null
        return Ticket(session, prefix).also { active = it }
    }

    fun current(ticket: Ticket, session: Long) = ticket === active && ticket.session == session
    fun clear() { active = null }
}

internal class StripAuxQueries(private val host: StripCandidateQueries.Host) {
    private fun sensitive() = PasswordFieldPolicy.isSensitive(host.service.currentInputEditorInfo)

    private var queryJob: Job? = null
    private val names = AuxQueryGate()
    private var unifiedSource: UnifiedCandidateSource? = null
    var unifiedWords: List<Pair<String, CandidateChipType>> = emptyList()
    // UnifiedChipMapping shows clipboard text as NORMAL, just like a learned prediction.
    // Keep its literal provenance when the expanded grid remaps the ticket.
    private var literalWords: Set<String> = emptySet()
    fun isLiteral(text: String) = text in literalWords

    fun clear() {
        queryJob?.cancel()
        names.clear()
        unifiedWords = emptyList()
        literalWords = emptySet()
    }

    fun schedule(preedit: String) {
        // m02074: when the remaining pinyin is empty (everything was committed) or too short to
        // match, cached auxiliary chips from the longer prefix must leave the strip too,
        // otherwise a partial commit keeps showing results for the whole segment.
        if (host.englishMode || preedit.length < 2 || sensitive()) {
            val hadRows = unifiedWords.isNotEmpty()
            clear()
            if (hadRows) host.requestRender()
            return
        }
        val ticket = names.begin(host.service.inputSessionId, preedit) ?: return
        queryJob?.cancel()
        unifiedWords = emptyList()
        literalWords = emptySet()
        queryJob = host.service.lifecycleScope.launch {
            val unified = if (unifiedSourcesEnabled()) withContext(Dispatchers.Default) {
                runCatching {
                    val source = unifiedSource ?: runCatching {
                        UnifiedCandidateSource.forContext(
                            host.context,
                            rankerProvider = { UserCandidateRanker.get(host.context) }
                        )
                    }.getOrNull()?.also { unifiedSource = it }
                    source?.query(preedit, UNIFIED_AUX_LIMIT).orEmpty()
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            if (!names.current(ticket, host.service.inputSessionId) || sensitive()) return@launch
            literalWords = unified.asSequence()
                .filter { it.kind == CandidateKind.CLIPBOARD }
                .map { it.text }.toSet()
            unifiedWords = unified.mapNotNull { hit ->
                UnifiedChipMapping.of(hit.kind)?.let { hit.text to it }
            }
            host.requestRender()
        }
    }

    /** 三.3B: unified aux sources default on; they share the strip preference file. */
    private fun unifiedSourcesEnabled(): Boolean = runCatching {
        host.enhancementPrefs.getBoolean(CandidateEnhancements.PREF_UNIFIED_SOURCES, true)
    }.getOrDefault(true)
}
