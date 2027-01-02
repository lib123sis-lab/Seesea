/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.data.prefs.VoiceQualityPreferences
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.core.runtime.ModelResidency
import com.k2fsa.sherpa.onnx.OfflineRecognizer

/** Owns the native recognizer until recording has fully stopped. */
internal class VoiceModelSession {
    var model: OfflineRecognizer? = null
        private set
    private var warmToken: Long? = null
    private var residency: ModelResidency.Lease? = null
    private var punctuationToken: Any? = null

    fun reserve() {
        residency = ModelResidency.enter(ModelResidency.Kind.VOICE, WarmVoiceModel::trim)
    }

    suspend fun prepare(
        service: FcitxInputMethodService,
        chosenLanguage: String,
        timeoutMs: Long,
        current: () -> Boolean,
    ): VoiceStartupTiming.Source? {
        var loaded: OfflineRecognizer? = null
        var source = VoiceStartupTiming.Source.COLD
        var lease: Long? = null
        try {
            withTimeout(timeoutMs) {
                withContext(Dispatchers.IO) {
                    val coroutine = currentCoroutineContext()
                    synchronized(WarmVoiceModel.preparationLock) {
                        coroutine.ensureActive()
                        val (ticket, cached) = WarmVoiceModel.claim(chosenLanguage)
                        // An explicit recording can use an already prepared recognizer even
                        // if power saving started mid-request. In that case never retain it.
                        if (AdaptiveInputPolicy.canPrewarm) lease = ticket
                        source = cached?.source ?: VoiceStartupTiming.Source.COLD
                        loaded = cached?.model ?: SherpaVoiceModels.createRecognizer(service, chosenLanguage)
                        coroutine.ensureActive()
                    }
                }
            }
            if (!current()) return null
            val previousModel = model
            model = loaded; loaded = null
            warmToken = lease
            if (previousModel != null) Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext,
                Runnable { runCatching { previousModel.release() } })
            return source
        } finally {
            loaded?.let { unused ->
                Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext,
                    Runnable { runCatching { unused.release() } })
            }
        }
    }

    fun preparePunctuation(service: FcitxInputMethodService, chosenLanguage: String) {
        // Let ASR finish the memory-intensive cold start before optional punctuation.
        if (VoiceLanguagePolicy.supportsChineseTerms(chosenLanguage) &&
            !AdaptiveInputPolicy.powerSave && VoiceQualityPreferences.neuralPunctuation(service) &&
            VoiceMemoryGuard.mayPreload(service)
        ) {
            val owner = VoicePunctuation.claim()
            punctuationToken = owner
            service.lifecycleScope.launch(Dispatchers.IO) {
                runCatching { VoicePunctuation.prepare(service, owner) }
            }
        }
    }

    fun detach(service: FcitxInputMethodService, keepWarm: Boolean): () -> Unit {
        val oldModel = model
        val lease = warmToken
        val claim = residency
        residency = null
        warmToken = null
        model = null
        val owner = punctuationToken
        punctuationToken = null
        return release@{
            if (oldModel == null && owner == null) return@release
            // Native shutdown can wait for a cold load. Never block the IME thread.
            Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable {
                if (oldModel != null) runCatching {
                    if (keepWarm && lease != null && AdaptiveInputPolicy.canPrewarm &&
                        ModelResidency.allows(claim)) {
                        WarmVoiceModel.recycle(lease, oldModel, service.applicationContext)
                    } else oldModel.release()
                }
                if (owner != null) runCatching { VoicePunctuation.release(owner) }
            })
        }
    }
}
