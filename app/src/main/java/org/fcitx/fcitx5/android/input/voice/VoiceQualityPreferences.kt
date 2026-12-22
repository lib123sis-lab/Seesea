// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context

/** Qwen3-ASR is bundled. Only punctuation options are persisted. */
internal object VoiceQualityPreferences {
    private const val FILE = "voice-quality"
    private const val KEY_NEURAL_PUNCTUATION = "neural-punctuation"

    fun autoPunctuation(context: Context): Boolean = preferences(context).getBoolean("auto-punctuation", true)

    fun setAutoPunctuation(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean("auto-punctuation", enabled).apply()
    }

    fun neuralPunctuation(context: Context): Boolean =
        preferences(context).getBoolean(KEY_NEURAL_PUNCTUATION, false)

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
