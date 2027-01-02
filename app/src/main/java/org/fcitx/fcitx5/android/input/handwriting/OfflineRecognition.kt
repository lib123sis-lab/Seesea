// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.data.prefs.TypingPreferences
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.data.theme.*
import android.os.Handler
import android.os.Looper
import android.widget.*
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.core.runtime.ModelResidency
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel
import org.fcitx.fcitx5.android.input.handwriting.offline.ZinniaModel
import org.fcitx.fcitx5.android.input.handwriting.offline.RecognitionWorker
import timber.log.Timber

/** Short cache is provisional; all model run/close operations share one serial owner. */
internal object OfflineRecognition {
    private val handler = Handler(Looper.getMainLooper())
    private var worker: RecognitionWorker<NeuralModel>? = null
    private var observedPreferences: android.content.SharedPreferences? = null
    private val modelPreferenceListener=android.content.SharedPreferences.OnSharedPreferenceChangeListener { preferences,key ->
        if(key==TypingPreferences.Tool.HANDWRITING.key && !preferences.getBoolean(key,true)) handler.post {
            if(observedPreferences?.getBoolean(TypingPreferences.Tool.HANDWRITING.key,true)==false) releaseNow()
        }
    }
    private var lease: ModelResidency.Lease? = null
    private val release = Runnable { if (idle) releaseNow() }
    private var idle = false
    private val dropIdle: () -> Unit = { if (idle) releaseNow() }
    fun activate(context: android.content.Context) {
        if(!InputToolPreferences.enabled(context,TypingPreferences.Tool.HANDWRITING)) { releaseNow();return }
        lease = ModelResidency.enter(ModelResidency.Kind.HANDWRITING, dropIdle)
        idle = false
        handler.removeCallbacks(release)
        if(observedPreferences==null) {
            observedPreferences=InputToolPreferences.preferences(context)
            observedPreferences!!.registerOnSharedPreferenceChangeListener(modelPreferenceListener)
        }
        val app=context.applicationContext
        if (worker == null) worker = RecognitionWorker({ NeuralModel(app).also { Timber.d("Handwriting model load=%d ms", it.loadMillis) } }, ContextCompat.getMainExecutor(app)) { Timber.w(it, "Handwriting model close failed") }
        worker!!.activate()
        if (AdaptiveInputPolicy.canPrewarm) warmUp()
    }
    fun cancel() { worker?.cancelPending() }
    fun resourceState() = worker?.resourceState() ?: RecognitionWorker.ResourceState.EMPTY
    fun releaseNow() {
        idle = false
        lease = null
        ModelResidency.forget(dropIdle)
        handler.removeCallbacks(release)
        observedPreferences?.unregisterOnSharedPreferenceChangeListener(modelPreferenceListener)
        observedPreferences=null
        worker?.release()
    }
    fun releaseAfterPause() {
        idle = true
        if (!AdaptiveInputPolicy.canPrewarm || !ModelResidency.allows(lease)) {
            releaseNow()
            return
        }
        cancel()
        handler.removeCallbacks(release)
        handler.postDelayed(release, minOf(ModelResidency.keepWarmMs(ModelResidency.Kind.HANDWRITING, false), AdaptiveInputPolicy.idleDelayMs))
    }
    fun submit(strokes: List<Array<FloatArray>>, chinese: Boolean, success: (NeuralModel.Recognition) -> Unit, failure: (Throwable) -> Unit) {
        worker!!.submit({ model -> model.recognize(strokes, chinese) }, { success(it) }, { failure(it) })
    }
    fun warmUp() {
        worker?.submit({ model -> model.warmUp() }, {}, { Timber.w(it, "Handwriting warm-up failed") })
    }
    fun submitFused(
        strokes: List<Array<FloatArray>>,
        chinese: Boolean,
        onTrack: (List<ZinniaModel.Match>) -> Unit,
        success: (NeuralModel.Fused) -> Unit,
        failure: (Throwable) -> Unit,
    ) {
        val currentWorker = worker ?: return failure(IllegalStateException("Handwriting worker is not ready"))
        currentWorker.submit(
            { model -> model.recognizeFused(strokes, chinese) { matches -> handler.post(RecognitionWorker.guardedCallback { onTrack(matches) }) } },
            { success(it) },
            { failure(it) },
        )
    }
}
