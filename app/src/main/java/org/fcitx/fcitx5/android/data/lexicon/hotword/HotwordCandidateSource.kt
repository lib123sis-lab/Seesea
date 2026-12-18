/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.data.lexicon.hotword

import org.fcitx.fcitx5.android.core.candidates.CandidateHit
import org.fcitx.fcitx5.android.core.candidates.CandidateKind
import org.fcitx.fcitx5.android.core.candidates.CandidateQuerySource

/**
 * Candidate source backed by [HotwordRepository] (a downloaded pack plus the builtin fallback).
 *
 * `CandidateQuerySource` deliberately has no `SENTENCE` kind yet – the sentence layer is owned by
 * `wiring-26key` and adding an enum value here would force a change in `CandidateSource.kt`. The
 * source therefore reuses [CandidateKind.HORIZONTAL_TABLE] and marks its hits with
 * `source = "hotword"`; the wiring can either give it a dedicated priority or translate the hits
 * into the real sentence layer later.
 *
 * The priority defaults to [DEFAULT_PRIORITY]: below ENGINE (0) so an exact engine candidate still
 * wins, and tied with the generic tables so the merge keeps its input order for equal priorities.
 */
internal class HotwordCandidateSource(
    private val lookup: (String, Int) -> List<Hotword> = { _, _ -> emptyList() },
    override val priority: Int = DEFAULT_PRIORITY,
) : CandidateQuerySource {

    override val kind: CandidateKind = CandidateKind.HORIZONTAL_TABLE

    override val source: String = "hotword"

    override fun query(prefix: String, limit: Int): List<CandidateHit> {
        if (limit <= 0) return emptyList()
        val key = prefix.trim().lowercase()
        if (key.isEmpty() || key.any { it !in 'a'..'z' }) return emptyList()
        return lookup(key, limit).map { CandidateHit(it.word, kind, priority, source) }
    }

    companion object {

        /** Between ENGINE (0) and NINEKEY_TABLE (1); see the class KDoc. */
        const val DEFAULT_PRIORITY = 1

        /** Build the source over a repository; the closure keeps the repository lazily loaded. */
        fun from(repository: () -> HotwordRepository?): HotwordCandidateSource =
            HotwordCandidateSource(lookup = { key, limit -> repository()?.lookup(key, limit).orEmpty() })
    }
}
