/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerResult
import com.k2fsa.sherpa.onnx.OnlineStream
import org.json.JSONObject

/**
 * Streaming sherpa-onnx decoder for the inline voice row.
 *
 * The model is a streaming zipformer transducer shipped as plain assets, so unlike the packed-model path
 * there is nothing to unpack and the first tap can start listening immediately. Partials come from
 * [OnlineRecognizer.getResult]; endpoint detection follows the recognizer's own rule triggers.
 */
internal class SherpaStreamingVoiceDecoder(
    private val recognizer: OnlineRecognizer,
    val stream: OnlineStream,
    private val resultObserver: ((ResultStructure) -> Unit)? = null,
) : OfflineVoiceDecoder {

    /** Structural counts for the opt-in synthetic-audio test; contains no transcript or scores. */
    internal data class ResultStructure(
        val phase: String,
        val tokens: Int,
        val scores: Int,
        val negative: Int,
        val zero: Int,
        val positive: Int,
        val nonfinite: Int,
    )

    private var endpointed = payload("text", "", null)

    private var pendingAudio = false

    override fun acceptWaveForm(samples: ShortArray, count: Int): Boolean {
        require(count in 0..samples.size)
        if (count > 0) {
            val floats = FloatArray(count) { samples[it] / 32768f }
            stream.acceptWaveform(floats, SAMPLE_RATE)
            pendingAudio = true
        }
        while (recognizer.isReady(stream)) recognizer.decode(stream)
        if (recognizer.isEndpoint(stream)) {
            val readable = recognizer.getResult(stream)
            observeResult("endpoint", readable)
            endpointed = payload("text", readable.text, readable)
            recognizer.reset(stream)
            pendingAudio = false
            return true
        }
        return false
    }

    override val result: String
        get() = endpointed

    override val partialResult: String
        get() {
            val readable = recognizer.getResult(stream)
            return payload("partial", readable.text, readable)
        }

    override val finalResult: String
        get() {
            // An endpoint already published its words and reset the stream. Finishing
            // that empty stream must not replay the last hypothesis or decode silence.
            if (!pendingAudio) return payload("text", "", null)
            pendingAudio = false
            stream.acceptWaveform(FloatArray(SAMPLE_RATE / 2), SAMPLE_RATE)
            stream.inputFinished()
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            val readable = recognizer.getResult(stream)
            observeResult("final", readable)
            return payload("text", readable.text, readable)
        }

    private fun observeResult(phase: String, result: OnlineRecognizerResult) {
        val observer = resultObserver ?: return
        if (result.text.isBlank()) return
        var negative = 0
        var zero = 0
        var positive = 0
        var nonfinite = 0
        for (value in result.ysProbs) {
            when {
                !value.isFinite() -> nonfinite++
                value < 0f -> negative++
                value > 0f -> positive++
                else -> zero++
            }
        }
        observer(ResultStructure(phase, result.tokens.size, result.ysProbs.size, negative, zero, positive, nonfinite))
    }

    private fun payload(key: String, text: String, result: OnlineRecognizerResult?): String {
        val transcript = if (result == null) text else
            VoiceRepeatGuard.clean(text, result.tokens, result.timestamps)
        val json = JSONObject().put(key, transcript)
        result?.let { VoiceAcousticConfidence.meanFromLogProbabilities(it.tokens.size, it.ysProbs) }
            ?.let { json.put("conf", it) }
        return json.toString()
    }
    override fun close() {
        runCatching { stream.release() }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
    }
}
