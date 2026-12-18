// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.os.Handler
import org.fcitx.fcitx5.android.core.runtime.ModelResidency
import android.os.Looper
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.EmptyCoroutineContext

/** One detached bilingual recognizer, never the microphone, stream or transcript. */
internal object WarmVoiceModel {
    private val idle = IdleSlot<OnlineRecognizer>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun claim() = idle.claim()

    // Called on IO only after OfflineRecorder has closed its stream.
    fun recycle(id: Long, model: OnlineRecognizer) {
        if (!idle.offer(id, model)) model.release()
        else main.post {
            val kind = ModelResidency.Kind.VOICE
            val wait = ModelResidency.keepWarmMs(kind, !ModelResidency.allows(kind))
            if (wait == 0L) releaseAsync(idle.expire(id))
            else main.postDelayed({ releaseAsync(idle.expire(id)) }, wait)
        }
    }

    fun trim() = releaseAsync(idle.claim().second)

    private fun releaseAsync(model: OnlineRecognizer?) {
        if (model != null) Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable {
            runCatching { model.release() }
        })
    }
}
