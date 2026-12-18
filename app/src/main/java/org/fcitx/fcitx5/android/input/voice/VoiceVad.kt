/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

/**
 * Bundled Silero VAD v5 (MIT, assets/voice/vad/silero_vad.onnx), wrapped by sherpa-onnx.
 *
 * The model always ships inside the APK: it never touches filesDir and never needs a download.
 * The recorder feeds 16 kHz PCM chunks; [isSpeech] reports the VAD state after that chunk.
 * Speech segments are drained immediately: endpointing only needs the live state, not the
 * decoded segment buffer.
 */
internal class VoiceVad(context: Context, threshold: Float = VAD_THRESHOLD) : AutoCloseable {

    private val vad: Vad = Vad(
        context.applicationContext.assets,
        VadModelConfig().apply {
            sileroVadModelConfig = SileroVadModelConfig(
                VAD_MODEL,
                threshold,
                VAD_MIN_SILENCE_SECONDS,
                VAD_MIN_SPEECH_SECONDS,
                VAD_WINDOW_SIZE,
                VAD_MAX_SPEECH_SECONDS,
            )
            sampleRate = 16_000
            numThreads = 1
            provider = "cpu"
            debug = false
        },
    )

    /** Feeds [count] samples and returns whether speech is currently detected. */
    fun isSpeech(samples: ShortArray, count: Int): Boolean {
        val floats = FloatArray(count) { samples[it] / 32768f }
        vad.acceptWaveform(floats)
        while (!vad.empty()) vad.pop()
        return vad.isSpeechDetected()
    }

    override fun close() {
        runCatching { vad.release() }
    }
}

/**
 * sherpa-onnx 的 Silero 配置里没有单独的 pre-roll/post-roll 字段，切分点的前后余量由下面两个
 * 参数推导（见 sherpa-onnx `voice-activity-detector.cc`）：
 *
 * - 段首 = 本次检测点 - (2 * window_size + min_speech_duration) ⇒ 前滚
 *   `2 * 512 / 16000 + 0.3 ≈ 0.36 s`，词首擦音（s/sh/x/f）不会落在段外；
 * - 段尾 = 最后一个语音窗口 + min_silence_duration ⇒ 后滚 `0.7 s`，词尾不会被立即截断。
 *
 * 因此 min_speech 同时是最短语音长度和前滚量：把它压到 0.2 s 以下会把气声/环境噪声当语音，
 * 前滚也会缩短。min_silence 取 0.6–0.8 s 区间里的 0.7 s：默认 0.5 s 会在带口音、语速慢时
 * 把一个词中间的短暂低谷当成句末。`VoiceSileroEndpoint.HANGOVER_SAMPLES` 必须与
 * [VAD_MIN_SILENCE_SECONDS] 保持同值，否则应用层和 VAD 层对「静音多久算说完」的判定会打架。
 */
private const val VAD_MODEL = "voice/vad/silero_vad.onnx"

/** Silero 概率阈值；低于它才算静音。 */
private const val VAD_THRESHOLD = 0.5f

/** 句末判定所需的静音时长（同时是切分后滚）。 */
private const val VAD_MIN_SILENCE_SECONDS = 0.7f

/** 最短语音时长，同时决定切分前滚（见上方 KDoc）。 */
private const val VAD_MIN_SPEECH_SECONDS = 0.3f

/** Silero v5 固定 512 采样点（32 ms）一窗。 */
private const val VAD_WINDOW_SIZE = 512

/** 单段硬上限，与录音的 120 s 上限一致。 */
private const val VAD_MAX_SPEECH_SECONDS = 120f
