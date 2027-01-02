/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.keycustom.BarBindings

/**
 * C4: language/model decisions extracted from [VoiceWindow] so they can be unit-tested and the
 * window stays an orchestrator (views, lifecycle, recorder).
 *
 * Dialect mode was withdrawn: persisted `wu`/`mixed` preferences and old shortcuts must fall back
 * to Chinese instead of trying to load a model that is not shipped in the default APK.
 */
internal object VoiceLanguagePolicy {

    const val CHINESE = "cn"
    const val ENGLISH = "en"

    fun forKeyboard(id: String): String = if (id in BarBindings.chinese) CHINESE else ENGLISH

    /** Maps a persisted/requested language to one that actually has a model. */
    fun effectiveLanguage(requested: String): String =
        if (requested == "wu" || requested == "mixed") CHINESE else requested

    // SenseVoice uses "zh" as a Mandarin prompt. Keep automatic language ID outside Chinese.
    fun recognitionHint(requested: String): String =
        if (effectiveLanguage(requested) == CHINESE) "zh" else "auto"

    /** Only the Chinese dictation path uses Chinese terms and punctuation preloading. */
    fun supportsChineseTerms(language: String): Boolean = language == CHINESE

    /**
     * Second model kept warm next to [language].
     * Chinese dictation hears English words often enough that keeping the English model resident
     * and choosing by confidence beats forcing every utterance through one model.
     */
    fun companionLanguage(language: String): String? =
        if (language == CHINESE) ENGLISH else null
}
