// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.json.JSONObject

/** A decoder stream owns its segments. A partial never advances the committed boundary. */
internal class VoiceHypotheses(initialLength: Int) {
    private val segments = VoiceSegments(initialLength)

    fun accept(json: String, language: String, completed: String, punctuate: () -> Boolean): String {
        val result = JSONObject(json)
        val text = result.optString("text")
        if (text.isBlank()) return completed
        val spoken = VoiceModelPlan.spokenLanguage(language, result.optString("language"))
        return segments.append(spoken, completed, VoiceMeaning.safe(text, AccentLexicon.boost(text))) { punctuate() }
    }

    fun preview(json: String?, last: String?): String? =
        JSONObject(json.orEmpty()).optString("partial").takeIf { it.isNotBlank() && it != last }
}
