/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import timber.log.Timber

internal class VoiceRecognitionActivity {
    private var previousText = ""
    fun accept(result: String, completed: Boolean): Boolean {
        val text = runCatching {
            JSONObject(result).optString(if (completed) "text" else "partial", "").trim()
        }.getOrDefault("")
        val changed = text.isNotEmpty() && text != previousText
        if (text.isNotEmpty()) previousText = text
        if (completed) previousText = ""
        return changed
    }
}

/** Recorder owns exactly one decoder and closes it on its worker. */
internal interface OfflineVoiceDecoder : AutoCloseable {
    fun acceptWaveForm(samples: ShortArray, count: Int): Boolean
    val result: String
    val partialResult: String
    val finalResult: String
}

/** Callbacks a decoder worker delivers; all of them are posted to the main thread. */
@androidx.annotation.Keep // Preserve the listener contract for release tests with synthetic PCM.
internal interface VoiceRecognitionListener {
    fun onPartialResult(hypothesis: String?)
    fun onResult(hypothesis: String?)
    fun onFinalResult(hypothesis: String?)
    fun onError(exception: Exception?)
    fun onTimeout()
}

/** Restored from APK reference. Decoder is owned and closed by its worker. */
class OfflineRecorder internal constructor(
    private val decoder: OfflineVoiceDecoder,
    private val onLevel: ((Float) -> Unit)? = null,
    /** Bundled Silero VAD factory; created on the worker thread, null keeps PCM energy. */
    private val vadFactory: (() -> VoiceVad?)? = null,
) {
    private val handler = Handler(Looper.getMainLooper())
    // 120 s of mono 16 kHz PCM plus an end marker, under 4 MiB even on a cold start.
    private val queue = VoicePacketQueue(120 * 16000 / 1600 + 2)
    /** Number of oldest PCM packets discarded because the decoder could not keep up. */
    internal val droppedFrames: Int get() = queue.droppedPackets
    private val endpoint = VoiceEndpointDetector()
    private val sileroEndpoint = VoiceSileroEndpoint()
    @Volatile private var vad: VoiceVad? = null
    @Volatile private var vadBroken = false
    private val releaseStarted = AtomicBoolean()
    private val releaseLock = Any()
    private val releaseCallbacks = mutableListOf<() -> Unit>()
    private var released = false
    @Volatile private var stopping = false
    @Volatile private var cancelled = false
    @Volatile private var captureError: Throwable? = null
    private var reader: Thread? = null
    private var worker: Thread? = null
    private val recorder: AudioRecord

    init {
        val minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) throw IOException("设备不支持 16 kHz 单声道录音")
        recorder = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 320000))
        } catch (denied: SecurityException) {
            throw IOException("无法使用麦克风，请检查录音权限", denied)
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IOException("麦克风初始化失败，可能正被其他应用占用")
        }
    }

    /** UI callbacks must never throw out of the main-thread dispatch: that would kill the process. */
    private inline fun postGuarded(crossinline block: () -> Unit) {
        handler.post {
            runCatching { block() }
                .onFailure { Timber.tag(TAG).w(it, "voice listener callback failed") }
        }
    }

    internal fun startListening(listener: VoiceRecognitionListener): Boolean {
        if (worker != null) return false
        recorder.startRecording()
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING)
            throw IOException("麦克风未开始录音，请检查系统麦克风开关")
        worker = Thread({
            // A throwable escaping this thread kills the whole process; release() must still run.
            runCatching {
                try {
                    vad = vadFactory?.let { factory ->
                        runCatching { factory() }
                            .onFailure { Timber.tag(TAG).w(it, "silero VAD init failed; using PCM energy") }
                            .getOrNull()
                    }
                    val activity = VoiceRecognitionActivity()
                    var endpointReached = false
                    var previousPartial: String? = null
                    while (true) {
                        val samples = queue.take()
                        if (cancelled || samples.isEmpty()) break
                        val pending = decoder as? PendingVoiceDecoder
                        pending?.awaitReady()
                        if (cancelled) break
                        val senseVoice = (pending?.current ?: decoder) as? SherpaVoiceDecoder
                        senseVoice?.skipPreview = stopping || queue.size > 2
                        val completed = decoder.acceptWaveForm(samples, samples.size)
                        val result: String
                        if (completed) {
                            previousPartial = null
                            result = decoder.result
                            postGuarded { if (!cancelled) listener.onResult(result) }
                        } else {
                            result = decoder.partialResult
                            // Stationary hypotheses arrive for every PCM packet. Only coalesce UI
                            // dispatch. VAD and endpoint decisions still consume every packet.
                            if (result != previousPartial) {
                                previousPartial = result
                                postGuarded { if (!cancelled) listener.onPartialResult(result) }
                            }
                        }
                        val changed = activity.accept(result, completed)
                        val decision = endpointDecision(samples, changed)
                        if (!endpointReached && decision != VoiceEndpointDetector.Decision.CONTINUE) {
                            endpointReached = true
                            stopping = true
                            runCatching { recorder.stop() }
                        }
                    }
                    if (!cancelled) {
                        captureError?.let { throw it }
                        val result = decoder.finalResult
                        postGuarded { if (!cancelled) listener.onFinalResult(result) }
                    }
                } catch (e: Throwable) {
                    // An Error on the decoder thread (native abort, OOM) used to escape this catch
                    // and leave the panel on "converting" with no callback at all.
                    postGuarded { if (!cancelled) listener.onError(e.asRecorderFailure()) }
                } finally {
                    release()
                }
            }.onFailure { Timber.tag(TAG).w(it, "voice decoder worker crashed") }
        }, "OfflineVoiceDecoder")
        reader = Thread({
            runCatching {
                try {
                    val buffer = ShortArray(1600)
                    var filled = 0
                    var capturedSamples = 0L
                    val levelMeter = VoiceLevelMeter()
                    while (!stopping) {
                        val count = recorder.read(buffer, filled, buffer.size - filled)
                        if (count < 0) {
                            if (!stopping) throw IOException("读取麦克风失败：$count")
                            break
                        }
                        if (count == 0) continue
                        if (cancelled) break
                        filled += count
                        if (filled < buffer.size) continue
                        onLevel?.let { listener ->
                            val level = levelMeter.sample(buffer, filled, SystemClock.elapsedRealtime())
                            if (level != null) postGuarded { if (!cancelled) listener(level) }
                        }
                        // Endpoint detection consumes the PCM timeline, including pauses. Removing
                        // zero packets joins utterances and makes decoded time shorter than capture.
                        // Coalesce partial platform reads to keep the queue bounded by audio
                        // duration even on devices that deliver unusually short buffers.
                        queue.offer(buffer.copyOf())
                        capturedSamples += filled
                        filled = 0
                        if (capturedSamples >= 120L * 16000) stopping = true
                    }
                    if (filled > 0 && !cancelled) queue.offer(buffer.copyOf(filled))
                    buffer.fill(0)
                } catch (e: Throwable) {
                    if (!cancelled) captureError = e
                } finally {
                    // Never wait unbounded for queue space: a slow native decoder can leave the
                    // queue full forever, then the worker never sees the end marker and no final
                    // result is ever delivered. Dropping the tail beats hanging on "converting".
                    var attempts = 0
                    while (!cancelled && !releaseStarted.get()) {
                        if (queue.offer(ShortArray(0), 100, TimeUnit.MILLISECONDS)) break
                        if (++attempts >= 20) { queue.clear(); queue.offer(ShortArray(0)); break }
                    }
                    if (cancelled && !releaseStarted.get()) queue.offer(ShortArray(0))
                    runCatching { recorder.stop() }
                }
            }.onFailure { Timber.tag(TAG).w(it, "voice capture thread crashed") }
        }, "OfflineVoiceCapture")
        try {
            worker!!.start()
        } catch (failure: Throwable) {
            // If the thread was never created, its finally block cannot free the decoder.
            worker = null
            release()
            throw failure
        }
        try {
            reader!!.start()
        } catch (failure: Throwable) {
            // Wake the otherwise permanently blocked queue.take() on the decoder worker.
            shutdown()
            throw failure
        }
        return true
    }

    /** Silero VAD when available; PCM energy after a VAD failure or when disabled. */
    private fun endpointDecision(samples: ShortArray, changed: Boolean): VoiceEndpointDetector.Decision {
        val active = vad ?: return endpoint.accept(samples, samples.size, changed)
        if (!vadBroken) {
            val speech = try {
                active.isSpeech(samples, samples.size)
            } catch (error: Throwable) {
                vadBroken = true
                Timber.tag(TAG).w(error, "silero VAD failed; falling back to PCM energy")
                return endpoint.accept(samples, samples.size, changed)
            }
            return sileroEndpoint.accept(samples.size, speech)
        }
        return endpoint.accept(samples, samples.size, changed)
    }

    fun stop() {
        stopping = true
        runCatching { recorder.stop() }
    }

    fun shutdown(onReleased: () -> Unit = {}) {
        cancelled = true
        (decoder as? PendingVoiceDecoder)?.cancelWait()
        val alreadyReleased = synchronized(releaseLock) {
            if (released) true else {
                releaseCallbacks += onReleased
                false
            }
        }
        if (alreadyReleased) {
            runCatching { onReleased() }
                .onFailure { Timber.tag(TAG).w(it, "voice release callback failed") }
        }
        stop()
        queue.clear()
        queue.offer(ShortArray(0))
        if (worker == null) release()
    }

    private fun release() {
        if (!releaseStarted.compareAndSet(false, true)) return
        stopping = true
        runCatching { recorder.stop() }
        queue.clear()
        // A cancelled worker can be interrupted while the microphone drains. Finish
        // ownership transfer first; skipping the callbacks would leak the recognizer.
        var interrupted = false
        val capture = reader
        while (capture != null && capture.isAlive) {
            try {
                capture.join()
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        // Each cleanup step is independent: a native release failure must not skip the callbacks
        // that tell the voice window the recorder is gone.
        runCatching { recorder.release() }
            .onFailure { Timber.tag(TAG).w(it, "AudioRecord release failed") }
        runCatching { decoder.close() }
            .onFailure { Timber.tag(TAG).w(it, "decoder close failed") }
        runCatching { vad?.close() }
        val callbacks = synchronized(releaseLock) {
            released = true
            releaseCallbacks.toList().also { releaseCallbacks.clear() }
        }
        callbacks.forEach { callback ->
            runCatching { callback() }
                .onFailure { Timber.tag(TAG).w(it, "voice release callback failed") }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    private companion object {
        const val TAG = "OfflineRecorder"
    }

    /** Turns any pipeline failure into something [VoiceRecognitionListener.onError] accepts. */
    private fun Throwable.asRecorderFailure(): Exception =
        this as? Exception ?: IllegalStateException("voice pipeline failure: $this", this)
}
