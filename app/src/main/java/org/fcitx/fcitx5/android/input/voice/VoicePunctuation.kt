/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.voice.VoicePackModels

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflinePunctuation
import com.k2fsa.sherpa.onnx.OfflinePunctuationConfig
import com.k2fsa.sherpa.onnx.OfflinePunctuationModelConfig
import timber.log.Timber
import java.io.File

/**
 * Optional neural punctuation for offline dictation.
 *
 * The pack ([VoicePackModels.PUNCT_PACK]) is installed by the voice model screen into
 * `filesDir/voice-models/punct`. The ONNX file carries its token table as model metadata, so the
 * runtime needs no separate tokens file. Loading is lazy: call [prepare] from an IO thread when a
 * recording session starts, then [punctuate] from the final-result callback.
 *
 * Every failure path returns null so dictation falls back to [VoiceRulePunctuator] instead of
 * losing recognized text; a failed load is not retried until the pack is re-installed ([release]).
 */
internal object VoicePunctuation {

    private const val MODEL_FILE = "model.int8.onnx"

    private val lock = Any()
    private val owner = java.util.concurrent.atomic.AtomicReference<Any?>()
    fun claim(): Any = Any().also { owner.set(it) }

    @Volatile private var engine: OfflinePunctuation? = null
    private var broken = false

    /** True when the pack is installed with the expected bytes; does not load the native model. */
    fun isAvailable(context: Context): Boolean =
        VoicePackModels.isAvailable(context, VoicePackModels.PUNCT_PACK)

    /** Loads the native model now; safe to call repeatedly and from an IO thread. */
    fun prepare(context: Context, token: Any) {
        synchronized(lock) {
            if (owner.get() !== token || engine != null || broken) return
            val pack = VoicePackModels.PUNCT_PACK
            if (!VoicePackModels.isAvailable(context, pack)) return
            val model = File(VoicePackModels.directory(context, pack), MODEL_FILE)
            try {
                val config = OfflinePunctuationConfig(
                    OfflinePunctuationModelConfig(model.absolutePath, 2, false, "cpu")
                )
                engine = OfflinePunctuation(null, config)
                Timber.i("voice punctuation: loaded %s", model.name)
            } catch (error: Throwable) {
                broken = true
                Timber.w(error, "voice punctuation: model load failed")
            }
        }
    }

    /**
     * Returns [text] with neural punctuation, or null when the pack is absent, the model is still
     * loading, or inference failed. Callers keep the original text in that case, so this never
     * blocks the final-result path on a cold model load.
     */
    fun punctuate(text: String): String? {
        if (text.isBlank() || engine == null) return null
        return try {
            synchronized(lock) {
                val current = engine ?: return null
                current.addPunctuation(text).trim().ifBlank { null }
            }
        } catch (error: Throwable) {
            Timber.w(error, "voice punctuation: inference failed")
            null
        }
    }

    /**
     * Pure branch selection shared by the final-text pipeline and the unit tests.
     *
     * [neural] returns null when the pack is absent or inference failed; the deterministic rule
     * punctuator then produces the fallback. Blank neural output or blank input also keeps the
     * rule result, so a misbehaving model cannot erase the transcript's punctuation.
     */
    internal inline fun resolve(
        text: String,
        neural: (String) -> String?,
        rules: (String) -> String,
    ): String {
        if (text.isBlank()) return text
        return neural(text)?.takeIf { VoiceMeaningGuard.preserves(text, it) } ?: rules(text)
    }

    /**
     * Drops the native model. Call after the pack is deleted or re-downloaded so the next
     * [prepare] reads the new file and a previous load failure can be retried.
     */
    fun release(token: Any) {
        val previous = synchronized(lock) {
            if (!owner.compareAndSet(token, null)) return
            val current = engine
            engine = null
            broken = false
            current
        }
        if (previous == null) return
        runCatching { previous.release() }
            .onFailure { Timber.w(it, "voice punctuation: release failed") }
    }
}
