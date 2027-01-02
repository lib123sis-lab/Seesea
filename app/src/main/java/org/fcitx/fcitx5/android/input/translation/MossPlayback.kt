// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.content.Context
import android.media.AudioAttributes
import org.fcitx.fcitx5.android.core.runtime.ModelResidency
import org.fcitx.fcitx5.android.input.voice.VoiceMemoryGuard
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One serial inference lane. No audio or translated text is persisted. */
internal class MossPlayback {
    @Volatile private var cancelled = false
    fun cancel() { cancelled = true }

    fun start(context: Context, text: String, language: String,
              started: () -> Unit, finished: (Int) -> Unit) {
        worker.execute {
            if (cancelled) return@execute
            var offset = 0
            val request = ++generation
            try {
                val model = model(context)
                if (canOverlap(context)) model.prepareGraphs { !cancelled }
                while (!cancelled && offset < text.length) {
                    val end = MossLanguages.end(text, offset, language)
                    val chunk = text.substring(offset, end).trim()
                    if (chunk.isNotEmpty()) {
                        val pcm = model.synthesize(chunk, language) { !cancelled }
                        if (cancelled) break
                        play(pcm, started)
                    }
                    offset = end
                }
            } catch (failure: Throwable) {
                if (!cancelled) {
                    releaseModel()
                    if (failure is ThreadDeath) throw failure
                }
            } finally {
                if (!cancelled) finished(offset)
                releaseLater(request)
            }
        }
    }

    private fun play(pcm: ShortArray, started: () -> Unit) {
        val channel = AudioFormat.CHANNEL_OUT_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val player = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(encoding)
                .setChannelMask(channel).setSampleRate(RATE).build())
            .setBufferSizeInBytes(maxOf(9600, AudioTrack.getMinBufferSize(RATE, channel, encoding)))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        try {
            if (cancelled) return
            player.play()
            var index = 0
            val deadline = SystemClock.elapsedRealtime() + pcm.size * 1000L / RATE + 4000L
            while (!cancelled && index < pcm.size) {
                val n = player.write(pcm, index, minOf(pcm.size-index, 2400), AudioTrack.WRITE_NON_BLOCKING)
                check(n >= 0 && SystemClock.elapsedRealtime() < deadline)
                if (n == 0) { Thread.sleep(8); continue }
                if (index == 0) started()
                index += n
            }
            while (!cancelled && player.playbackHeadPosition < pcm.size) {
                check(SystemClock.elapsedRealtime() < deadline)
                Thread.sleep(10)
            }
        } finally {
            runCatching { player.pause(); player.flush() }
            player.release()
        }
    }

    companion object {
        private const val RATE = 48000
        private val worker = ScheduledThreadPoolExecutor(1) { task -> Thread(task, "Seesea-TTS").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        } }
        @Volatile private var cached: MossModel? = null
        private var generation = 0L
        private fun model(context: Context) =
            cached ?: MossModel(MossFiles.prepare(context)).also { cached = it }

        private fun canOverlap(context: Context) =
            Runtime.getRuntime().availableProcessors() >= 2 &&
                ModelResidency.mayPrewarm(SystemClock.elapsedRealtime()) &&
                (VoiceMemoryGuard.headroom(context) ?: 0) >= 1408L

        private fun releaseLater(request: Long) {
            worker.schedule({ if (generation == request) releaseModel() }, 15, TimeUnit.SECONDS)
        }

        // A validated translation may be read next. Prepare only its graphs, never
        // synthesize the user's text speculatively or create files on IME startup.
        fun prepare(context: Context, tag: String, valid: () -> Boolean) {
            if (MossLanguages.language(tag) == null) return
            worker.execute {
                if (!valid() || !canOverlap(context)) return@execute
                val request = ++generation
                try {
                    model(context).prepareGraphs(valid)
                } catch (failure: Throwable) {
                    releaseModel()
                    if (failure is ThreadDeath) throw failure
                } finally {
                    releaseLater(request)
                }
            }
        }

        fun trimIdle() {
            // The serial worker never closes a session mid-inference.
            if (cached != null) worker.execute { releaseModel() }
        }

        private fun releaseModel() { cached?.close(); cached = null }
    }
}
