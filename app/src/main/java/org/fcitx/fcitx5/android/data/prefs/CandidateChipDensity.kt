/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.prefs

/**
 * 三.1: two chip densities, switched from the long-press menu and persisted in the same
 * `candidate_enhancements` prefs file as the other strip toggles. Comfortable is the default.
 */
internal enum class CandidateChipDensity(val prefValue: String) {
    COMFORTABLE("comfortable"),
    COMPACT("compact");

    companion object {
        const val PREF_FILE = "candidate_enhancements"
        const val PREF_KEY = "chip_density"

        /** 二.1: 26-key context-scoring switch, default on, stored next to the strip toggles. */
        const val PREF_CONTEXT_SCORING = "context_scoring"

        /** 三.3B: unified learning/contact/clipboard/emoji source switch, default on. */
        const val PREF_UNIFIED_SOURCES = "unified_sources"

        /** m03782: exact-code curated phrase promotion switch, default on. */
        const val PREF_PREFER_PHRASE = "prefer_phrase"

        fun contextScoringEnabled(enabled: Boolean?): Boolean = enabled ?: true

        fun unifiedSourcesEnabled(enabled: Boolean?): Boolean = enabled ?: true

        fun preferPhraseEnabled(enabled: Boolean?): Boolean = enabled ?: true

        fun fromRaw(raw: String?): CandidateChipDensity =
            values().firstOrNull { it.prefValue == raw } ?: COMFORTABLE

        fun toggled(current: CandidateChipDensity): CandidateChipDensity =
            if (current == COMPACT) COMFORTABLE else COMPACT
    }
}
