/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.prefs

/** Candidate ranking and source preferences, independent of presentation. */
internal object CandidateEnhancements {
    const val PREF_FILE = "candidate_enhancements"
    const val PREF_CONTEXT_SCORING = "context_scoring"
    const val PREF_UNIFIED_SOURCES = "unified_sources"
    const val PREF_PREFER_PHRASE = "prefer_phrase"

    fun contextScoringEnabled(enabled: Boolean?): Boolean = enabled ?: true
    fun unifiedSourcesEnabled(enabled: Boolean?): Boolean = enabled ?: true
    fun preferPhraseEnabled(enabled: Boolean?): Boolean = enabled ?: true
}
