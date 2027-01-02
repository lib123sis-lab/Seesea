// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.os.Handler
import org.fcitx.fcitx5.android.core.runtime.ModelResidency
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.EmptyCoroutineContext

/** One detached bilingual recognizer, never the microphone, stream or transcript. */
internal object WarmVoiceModel {
    class Cached(val model: OfflineRecognizer, val source: VoiceStartupTiming.Source)
    private val idle = IdleSlot<Cached>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    @Volatile private var lastUse = -300_001L

    val preparationLock = Any()
    @Volatile private var anticipateUntil = 0L

    fun claim(): Pair<Long, Cached?> {
        anticipateUntil = 0L
        return idle.claim()
    }

    // The native recognizer captures the language in its constructor. A prewarm can
    // race a switch, so validate the actual model under preparationLock on the IO thread.
    fun claim(language: String): Pair<Long, Cached?> {
        lastLanguage = language
        val (id, cached) = claim()
        if (cached != null && cached.model.config.modelConfig.senseVoice.language !=
            VoiceLanguagePolicy.recognitionHint(language)) {
            cached.model.release()
            return id to null
        }
        return id to cached
    }

    // Only a natural expiry after repeated use arms one speculative reload. Entering
    // translation, handwriting, power saving or a memory trim disarms it immediately.
    fun anticipated(): Boolean = anticipateUntil > android.os.SystemClock.elapsedRealtime() &&
        ModelResidency.allows(ModelResidency.Kind.VOICE)

    // Called only for an explicit voice request, before the panel is inflated. A slow
    // worker must never steal a recognizer after the live recorder has claimed it.
    @Volatile private var lastLanguage = VoiceLanguagePolicy.CHINESE

    fun beginRequest(context: android.content.Context, language: String) {
        lastLanguage = language
        val app = context.applicationContext
        val kind = ModelResidency.Kind.VOICE
        ModelResidency.enter(kind, ::trim)
        val epoch = idle.epochIfEmpty() ?: return
        Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable {
            synchronized(preparationLock) {
                if (!ModelResidency.allows(kind) || idle.epochIfEmpty() != epoch ||
                    retention(app, remember = false) == 0L) return@synchronized
                val model = runCatching {
                    SherpaVoiceModels.createRecognizer(app, language)
                }.getOrNull() ?: return@synchronized
                val prepared = Cached(model, VoiceStartupTiming.Source.PREWARMED)
                if (!ModelResidency.allows(kind) || !idle.offer(epoch, prepared)) {
                    model.release()
                } else {
                    // Covers a panel that failed to attach or was cancelled in flight.
                    main.postDelayed({ releaseAsync(idle.expire(epoch)) }, 5_000L)
                }
            }
        })
    }

    fun anticipate(context: android.content.Context) {
        synchronized(preparationLock) {
            if (!anticipated()) return
            anticipateUntil = 0L
            if (retention(context, remember = false) < 120_000L) return
            val (id, existing) = idle.claim()
            val prepared = existing ?: runCatching {
                Cached(SherpaVoiceModels.createRecognizer(context, lastLanguage),
                    VoiceStartupTiming.Source.PREWARMED)
            }.getOrNull() ?: return
            if (!ModelResidency.allows(ModelResidency.Kind.VOICE) || !idle.offer(id, prepared)) {
                prepared.model.release()
            } else main.postDelayed({ releaseAsync(idle.expire(id)) }, 30_000L)
        }
    }

    private fun retention(context: android.content.Context, remember: Boolean = true): Long = runCatching {
        val info = android.app.ActivityManager.MemoryInfo()
        val manager = context.getSystemService(android.app.ActivityManager::class.java) ?: return 0L
        manager.getMemoryInfo(info)
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val hot = android.os.Build.VERSION.SDK_INT >= 29 && power != null &&
            power.currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE
        val now = android.os.SystemClock.elapsedRealtime()
        val recent = now - lastUse in 0L..300_000L
        if (remember) lastUse = now
        VoiceStartup.retention(info.totalMem shr 20, (info.availMem - info.threshold) shr 20,
            info.lowMemory || manager.isLowRamDevice || hot || power?.isPowerSaveMode == true, recent)
    }.getOrDefault(0L)

    // Called on IO only after OfflineRecorder has closed its stream.
    fun recycle(id: Long, model: OfflineRecognizer, context: android.content.Context) {
        val frequent = android.os.SystemClock.elapsedRealtime() - lastUse in 0L..300_000L
        val budget = retention(context)
        if (!idle.offer(id, Cached(model, VoiceStartupTiming.Source.REUSED))) model.release()
        else main.post {
            val kind = ModelResidency.Kind.VOICE
            val wait = if (ModelResidency.allows(kind)) budget else 0L
            if (wait == 0L) releaseAsync(idle.expire(id))
            else main.postDelayed({
                val expired = idle.expire(id)
                if (expired != null && frequent && wait >= 120_000L) {
                    anticipateUntil = android.os.SystemClock.elapsedRealtime() + 60_000L
                }
                releaseAsync(expired)
            }, wait)
        }
    }

    fun trim() = releaseAsync(claim().second)

    private fun releaseAsync(cached: Cached?) {
        if (cached != null) Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable {
            runCatching { cached.model.release() }
        })
    }
}
