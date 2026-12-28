// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import com.k2fsa.sherpa.onnx.OfflineRecognizer
import org.json.JSONObject

/** Qwen3-ASR re-decodes a bounded utterance. Only the endpoint commits text. */
internal class QwenVoiceDecoder(decode: (FloatArray) -> String) : OfflineVoiceDecoder {
    var skipPreview = false
    private val audio = QwenAudioWindow(decode)
    constructor(recognizer: OfflineRecognizer) : this({ samples ->
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    })
    override fun acceptWaveForm(samples: ShortArray, count: Int) = audio.append(samples, count, !skipPreview)
    override val result get() = JSONObject().put("text", audio.committed).toString()
    override val partialResult get() = JSONObject().put("partial", audio.preview).toString()
    override val finalResult get() = JSONObject().put("text", audio.finish()).toString()
    override fun close() = audio.clear()
}
