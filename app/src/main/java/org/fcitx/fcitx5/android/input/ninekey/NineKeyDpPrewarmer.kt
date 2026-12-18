/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.view.View
import androidx.core.view.doOnPreDraw
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon

/** Runs only after the attached keyboard has had its first drawing traversal. */
internal class NineKeyDpPrewarmer(
    keyboard: View,
    trace: () -> Boolean,
    onReady: () -> Unit,
) {
    private val gate = NineKeyDpPrewarmGate()

    init {
        keyboard.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                val attachment = gate.newAttachment()
                view.doOnPreDraw {
                    val ready = Runnable {
                        if (!gate.frameCommitted(attachment)) return@Runnable
                        if (trace()) FixtureTimingTrace.log("G112Probe", "frameReadyMs=${SystemClock.elapsedRealtime()}")
                        onReady()
                    }
                    val observer = view.viewTreeObserver
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view.isHardwareAccelerated && observer.isAlive) {
                        observer.registerFrameCommitCallback(ready)
                    } else {
                        view.post(ready)
                    }
                }
            }

            override fun onViewDetachedFromWindow(view: View) {
                gate.newAttachment()
            }
        })
    }

    fun cancelPending() = gate.cancelPending()

    fun request(snapshot: NineKeyLexicon.Snapshot, trace: Boolean, warm: () -> Unit) {
        if (snapshot.full.size == 0) return
        val ticket = gate.reserve(NineKeyLexicon.generation()) ?: return
        Thread({
            val currentGeneration = NineKeyLexicon.generation()
            val currentFull = NineKeyLexicon.current()?.full
            if (!gate.begin(ticket, currentGeneration) || currentFull !== snapshot.full) return@Thread
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            val start = SystemClock.elapsedRealtime()
            val success = runCatching(warm).isSuccess
            if (trace) FixtureTimingTrace.log(
                "G112Probe",
                "generation=$currentGeneration full=${snapshot.full.size} startMs=$start " +
                    "doneMs=${SystemClock.elapsedRealtime()} success=$success",
            )
        }, "ninekey-dp-prewarm").apply { isDaemon = true }.start()
    }
}
