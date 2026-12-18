// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** A tap owns one offline engine until completion, stop, source edit or panel disposal. */
internal class TranslationSpeech(
    private val app: Context,
    private val changed: () -> Unit = {},
    private val unavailable: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var epoch = 0
    private val initTimeout = Runnable { finish(epoch, true) }
    val playing get() = engine != null
    var audible = false
        private set

    fun read(text: String, tag: String) {
        stop()
        if (text.isBlank()) return
        val id = epoch
        runCatching {
            engine = TextToSpeech(app) { status ->
                main.post {
                    if (epoch != id) return@post
                    main.removeCallbacks(initTimeout)
                    runCatching {
                        check(status == TextToSpeech.SUCCESS)
                        speak(checkNotNull(engine), text, tag, id)
                    }.onFailure { finish(id, true) }
                }
            }
            main.postDelayed(initTimeout, 10_000L)
            changed()
        }.onFailure { finish(id, true) }
    }

    private fun speak(tts: TextToSpeech, text: String, tag: String, id: Int) {
        val locale = Locale.forLanguageTag(when (tag) {
            "zh" -> "zh-CN"
            "zh-Hant" -> "zh-TW"
            else -> tag
        })
        val voice = tts.voices.orEmpty().filter {
            it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }.maxByOrNull { it.quality + if (it.locale.country == locale.country) 1000 else 0 }
        check(voice != null && tts.setVoice(voice) == TextToSpeech.SUCCESS)
        check(tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                main.post {
                    if (id == epoch && engine === tts && !audible) {
                        audible = true
                        changed()
                    }
                }
            }
            override fun onDone(utteranceId: String?) {
                if (utteranceId == "last") main.post { finish(id, false) }
            }
            @Deprecated("Legacy engine error callback")
            override fun onError(utteranceId: String?) {
                main.post { finish(id, true) }
            }
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                main.post { finish(id, false) }
            }
        }) == TextToSpeech.SUCCESS)
        var start = 0
        while (start < text.length) {
            val end = SpeechBoundary.end(text, start, TextToSpeech.getMaxSpeechInputLength() - 1)
            val key = if (end == text.length) "last" else start.toString()
            check(tts.speak(text.substring(start, end), TextToSpeech.QUEUE_ADD, null, key) == TextToSpeech.SUCCESS)
            start = end
        }
    }

    private fun finish(id: Int, failed: Boolean) {
        if (id != epoch) return
        stop()
        if (failed) unavailable()
    }

    fun stop() {
        epoch++
        main.removeCallbacks(initTimeout)
        val old = engine ?: return
        engine = null
        audible = false
        runCatching { old.stop() }
        runCatching { old.shutdown() }
        changed()
    }
    fun close() = stop()
}
