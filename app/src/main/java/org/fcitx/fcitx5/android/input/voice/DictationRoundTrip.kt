// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.input.translation.TranslationClient

/** Only the current corrected utterance is translated. Never store it in translation history. */
internal class DictationRoundTrip(private val app: Context) {
    private var active: TranslationClient? = null

    fun close() {
        active?.close()
        active = null
    }

    fun start(text: String, done: (String?) -> Unit) {
        val zh = HyPrompt.languages.indexOf("zh")
        val en = HyPrompt.languages.indexOf("en")
        close()
        var returning = false
        // Keep the verified model bound between both directions.
        val client = TranslationClient(app) { raw, _ ->
            val value = raw?.trim().orEmpty()
            if (!returning && value.any { it in 'a'..'z' || it in 'A'..'Z' }) {
                returning = true
                active?.request(en, zh, value, dictation = true)
            } else {
                close()
                done(if (returning && value.any { it in '一'..'鿿' })
                    SpokenChinese.backTranslation(text, value) else null)
            }
        }
        active = client
        client.request(zh, en, text, dictation = true)
    }
}
