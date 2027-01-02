// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import org.fcitx.fcitx5.android.core.runtime.ModelResidency

internal object SpeechPlayback {
    enum class Action { WAIT, COMPLETE, FAILED }

    fun deadline(now: Long, length: Int, maxSegment: Int): Long =
        now + 60_000L + minOf(length, maxSegment) * 2_000L

    fun action(started: Boolean, playing: Boolean, expired: Boolean, previouslyIdle: Boolean) = when {
        expired && playing -> Action.FAILED
        playing -> Action.WAIT
        !started -> Action.FAILED
        // Give engines that briefly report idle between chunks one more interval.
        !previouslyIdle && !expired -> Action.WAIT
        else -> Action.COMPLETE
    }
}

/** A tap owns one offline engine until completion, stop, source edit or panel disposal. */
internal class TranslationSpeech(
    private val app: Context,
    private val changed: () -> Unit = {},
    private val unavailable: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var local: MossPlayback? = null
    private var engine: TextToSpeech? = null
    @Volatile private var epoch = 0
    private var timeout: Runnable? = null

    private fun clearTimeout() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
    }

    private fun arm(id: Int, delayMs: Long, onTimeout: () -> Unit) {
        clearTimeout()
        val task = Runnable { if (id == epoch) onTimeout() }
        timeout = task
        main.postDelayed(task, delayMs)
    }

    // Some engines accept speak() but omit onStart, onDone or onError. Check
    // actual playback before timing out, including slow readers and long text.
    private fun watch(tts: TextToSpeech, id: Int, deadline: Long, previouslyIdle: Boolean = false) {
        arm(id, 15_000L) {
            if (engine === tts) {
                val active = runCatching { tts.isSpeaking }.getOrDefault(false)
                val expired = android.os.SystemClock.uptimeMillis() >= deadline
                when (SpeechPlayback.action(audible, active, expired, previouslyIdle)) {
                    SpeechPlayback.Action.FAILED -> finish(id, true)
                    SpeechPlayback.Action.COMPLETE -> finish(id, false)
                    SpeechPlayback.Action.WAIT -> watch(tts, id, deadline, !active)
                }
            }
        }
    }

    val playing get() = local != null || engine != null
    var audible = false
        private set

    fun prepare(tag: String) {
        val id = epoch
        MossPlayback.prepare(app.applicationContext, tag) {
            id == epoch && ModelResidency.allows(ModelResidency.Kind.TRANSLATION) &&
                ModelResidency.mayPrewarm(android.os.SystemClock.elapsedRealtime())
        }
    }

    fun read(text: String, tag: String) {
        stop()
        if (text.isBlank()) return
        val id = epoch
        val language = MossLanguages.language(tag)
        if (language == null) {
            readSystem(text, tag, id)
            return
        }
        val job = MossPlayback()
        local = job
        changed()
        job.start(app.applicationContext, text, language, started = {
            main.post {
                if (epoch == id && local === job && !audible) {
                    audible = true
                    changed()
                }
            }
        }, finished = { offset ->
            main.post {
                if (epoch != id || local !== job) return@post
                if (offset == text.length) finish(id, false)
                else {
                    local = null
                    audible = false
                    readSystem(text.substring(offset), tag, id)
                }
            }
        })
    }

    private fun readSystem(text: String, tag: String, id: Int) {
        runCatching {
            engine = TextToSpeech(app) { status ->
                main.post {
                    if (epoch != id) return@post
                    clearTimeout()
                    runCatching {
                        check(status == TextToSpeech.SUCCESS)
                        speak(checkNotNull(engine), text, tag, id)
                    }.onFailure { finish(id, true) }
                }
            }
            arm(id, 10_000L) { finish(id, true) }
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
        // A long utterance must not inherit the deadline of the preceding segment.
        val maxSegment = TextToSpeech.getMaxSpeechInputLength() - 1
        fun watchSegment() = watch(tts, id,
            SpeechPlayback.deadline(android.os.SystemClock.uptimeMillis(), text.length, maxSegment))
        check(tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                main.post {
                    if (id == epoch && engine === tts) {
                        watchSegment()
                        if (!audible) {
                            audible = true
                            changed()
                        }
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
            val end = SpeechBoundary.end(text, start, maxSegment)
            val key = if (end == text.length) "last" else start.toString()
            check(tts.speak(text.substring(start, end), TextToSpeech.QUEUE_ADD, null, key) == TextToSpeech.SUCCESS)
            start = end
        }
        watchSegment()
    }

    private fun finish(id: Int, failed: Boolean) {
        if (id != epoch) return
        stop()
        if (failed) unavailable()
    }

    fun stop() {
        epoch++
        clearTimeout()
        val job = local
        local = null
        job?.cancel()
        val old = engine
        if (job == null && old == null) return
        engine = null
        audible = false
        runCatching { old?.stop() }
        runCatching { old?.shutdown() }
        changed()
    }
    fun close() = stop()
}
