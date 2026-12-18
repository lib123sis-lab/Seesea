/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

/**
 * Pure policy decisions for [VoiceWindow]: which models count as "ready", and which language a finished segment should be formatted with.
 *
 * Keeping these out of the 900-line window lets the host unit tests cover them, and keeps the
 * window focused on view/recognition orchestration.
 */
object VoiceModelPlan {

    /** Legacy dialects were folded into Chinese; the window normalizes before it gets here. */
    fun normalized(language: String): String = VoiceLanguagePolicy.effectiveLanguage(language)

    fun ready(language: String, hasPrimary: Boolean): Boolean =
        if (normalized(language) == "cn") hasPrimary else hasPrimary

    /** Mixed/cn recordings may come back tagged `en`; the tag wins, otherwise the window language. */
    fun spokenLanguage(language: String, detected: String): String {
        val effective = normalized(language)
        val detectedEffective = normalized(detected)
        return if (detectedEffective == "cn" && effective != "cn") effective else
            detected.ifBlank { effective }
    }
}