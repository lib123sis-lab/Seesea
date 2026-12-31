// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.Deferred
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.input.translation.DictationAttempt
import org.fcitx.fcitx5.android.input.translation.DictationSegments
import org.fcitx.fcitx5.android.input.translation.TranslationClient

/** Only the current corrected utterance is translated. Never store it in translation history. */
internal class DictationRoundTrip(private val app: Context) {
    private val relay = DictationRelay()
    private val segments = DictationSegments()
    private val main = Handler(Looper.getMainLooper())
    private var timeout: Runnable? = null
    var timedOut = false
        private set
    private var active: TranslationClient? = null
    // The same release signal applies to manual retries until this panel is gone.
    var voiceRelease: Deferred<Unit>? = null
    var preferPlain = false

    private fun disconnect() {
        timeout?.let(main::removeCallbacks)
        timeout = null
        val previous = active
        active = null
        previous?.close()
    }

    fun close() {
        relay.clear()
        segments.clear()
        voiceRelease = null
        preferPlain = false
        disconnect()
    }

    fun start(text: String, preview: (String) -> Unit, done: (String?) -> Unit) {
        val zh = HyPrompt.languages.indexOf("zh")
        val en = HyPrompt.languages.indexOf("en")
        if (!relay.sameSource(text)) segments.clear()
        val request = relay.begin(text)
        disconnect()
        timedOut = false
        val attempt = DictationAttempt(segments, SystemClock::elapsedRealtime)
        attempt.voiceRelease = voiceRelease
        attempt.original = text
        attempt.preferPlain = preferPlain
        val retry = relay.english(request)
        // Keep the verified model bound between both directions.
        val client = TranslationClient(app, attempt = attempt, onPartial = { prefix ->
            relay.streaming(request, prefix)?.let(preview)
        }) response@{ raw, _ ->
            if (!relay.current(request)) return@response
            timedOut = attempt.remainingMs() == 0L
            val value = raw?.takeUnless { timedOut }?.trim().orEmpty()
            if (relay.remember(request, value)) {
                active?.request(en, zh, value, dictation = true)
            } else {
                val result = relay.preview(request, value)?.let { SpokenChinese.backTranslation(text, it) }
                if (relay.finish(request, result != null)) {
                    disconnect()
                    // A nonblank response with no return-language text passed segment
                    // checks but failed the complete utterance. Do not replay it forever.
                    if (result != null || value.isNotEmpty()) segments.clear()
                    done(result)
                }
            }
        }
        active = client
        // Also bound non-decoding time, including dictionary work and thermal delays.
        timeout = Runnable {
            if (relay.finish(request, false)) {
                timedOut = true
                disconnect()
                done(null)
            }
        }.also { main.postDelayed(it, attempt.remainingMs()) }
        if (retry != null) client.request(en, zh, retry, dictation = true)
        else client.request(zh, en, text, dictation = true)
    }
}
