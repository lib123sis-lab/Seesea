// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.input.translation.TranslationClient

/** Only the current corrected utterance is translated. Never store it in translation history. */
internal class DictationRoundTrip(private val app: Context) {
    private val relay = DictationRelay()
    private var active: TranslationClient? = null

    private fun disconnect() {
        val previous = active
        active = null
        previous?.close()
    }

    fun close() {
        relay.clear()
        disconnect()
    }

    fun start(text: String, preview: (String) -> Unit, done: (String?) -> Unit) {
        val zh = HyPrompt.languages.indexOf("zh")
        val en = HyPrompt.languages.indexOf("en")
        val request = relay.begin(text)
        disconnect()
        val retry = relay.english(request)
        // Keep the verified model bound between both directions.
        val client = TranslationClient(app, onPartial = { prefix ->
            relay.preview(request, prefix)?.let(preview)
        }) response@{ raw, _ ->
            if (!relay.current(request)) return@response
            val value = raw?.trim().orEmpty()
            if (relay.remember(request, value)) {
                active?.request(en, zh, value, dictation = true)
            } else {
                val result = relay.preview(request, value)?.let { SpokenChinese.backTranslation(text, it) }
                if (relay.finish(request, result != null)) {
                    disconnect()
                    done(result)
                }
            }
        }
        active = client
        if (retry != null) client.request(en, zh, retry, dictation = true)
        else client.request(zh, en, text, dictation = true)
    }
}
