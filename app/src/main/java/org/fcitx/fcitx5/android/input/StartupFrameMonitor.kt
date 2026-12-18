// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.core.view.doOnPreDraw
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace

internal class StartupFrameMonitor(val root: View, private val session: () -> Long) {
    /** One-shot, synthetic-editor-only breakdown of work before the first pre-draw. */
    data class StartupMeasureSample(
        val startMs: Long, val durationUs: Long, val cpuUs: Long,
        val widthSpec: Int, val heightSpec: Int, val measuredWidth: Int, val measuredHeight: Int,
    )
    class StartupFrameProbe(val session: Long, val startMs: Long, val attachedAtStart: Boolean) {
        var attachMs = if (attachedAtStart) 0L else -1L
        var measureFirstMs = -1L
        var measureUs = 0L
        var measureCount = 0
        val measureSamples = ArrayList<StartupMeasureSample>(8)
        var layoutFirstMs = -1L
        var layoutUs = 0L
        var layoutCount = 0
        var vsyncMs = -1L
        var postMs = -1L
        // Samples are captured only after startInput arms this synthetic-editor probe.
        val ancestorSamples = ArrayList<String>(8)
        val sizeCalls = IntArray(9)
        val backgroundSame = IntArray(9)
        val paddingSame = IntArray(9)
        val insetsCalls = IntArray(9)
        val insetsSame = IntArray(9)
        fun bucket() = measureCount.coerceAtMost(8)
    }
    var startupFrameProbe: StartupFrameProbe? = null
        private set

    fun arm(info: EditorInfo, virtualKeyboard: Boolean) {
        startupFrameProbe?.let { G61MeasureProbe.clearSession(it) }
        if (!BuildConfig.DEBUG || info.packageName != "org.fcitx.v058fixture" || !virtualKeyboard) {
            startupFrameProbe = null
            return
        }
        val probe = StartupFrameProbe(session(), android.os.SystemClock.elapsedRealtime(), root.isAttachedToWindow)
        G61MeasureProbe.beginSession(probe)
        startupFrameProbe = probe
        root.post {
            if (startupFrameProbe === probe) probe.postMs = android.os.SystemClock.elapsedRealtime() - probe.startMs
        }
        android.view.Choreographer.getInstance().postFrameCallback {
            if (startupFrameProbe === probe) probe.vsyncMs = android.os.SystemClock.elapsedRealtime() - probe.startMs
        }
        root.doOnPreDraw {
            if (startupFrameProbe === probe) {
                startupFrameProbe = null
                G61MeasureProbe.clearSession(probe)
                if (probe.session == session()) {
                    FixtureTimingTrace.log("G61Probe", "layoutDiag attachedAtStart=${if (probe.attachedAtStart) 1 else 0} " +
                        "attachMs=${probe.attachMs} postMs=${probe.postMs} vsyncMs=${probe.vsyncMs} " +
                        "measureFirstMs=${probe.measureFirstMs} measureUs=${probe.measureUs} measureCount=${probe.measureCount} " +
                        "layoutFirstMs=${probe.layoutFirstMs} layoutUs=${probe.layoutUs} layoutCount=${probe.layoutCount} " +
                        "preDrawMs=${android.os.SystemClock.elapsedRealtime() - probe.startMs}")
                    fun spec(spec: Int): String {
                        val mode = when (View.MeasureSpec.getMode(spec)) {
                            View.MeasureSpec.EXACTLY -> "E"
                            View.MeasureSpec.AT_MOST -> "A"
                            else -> "U"
                        }
                        return mode + View.MeasureSpec.getSize(spec)
                    }
                    val passes = probe.measureSamples.mapIndexed { index, sample ->
                        "$index:${sample.startMs}:${sample.durationUs}:${spec(sample.widthSpec)}:${spec(sample.heightSpec)}:${sample.measuredWidth}x${sample.measuredHeight}"
                    }.joinToString(",")
                    FixtureTimingTrace.log("G61Probe", "measurePasses startMs:durationUs:widthSpec:heightSpec:result=$passes")
                    val cpu = probe.measureSamples.mapIndexed { index, sample -> "$index:${sample.cpuUs}" }.joinToString(",")
                    FixtureTimingTrace.log("G61Probe", "measureCpuUs index:cpuUs=$cpu")
                    FixtureTimingTrace.log("G61Probe", "ancestorPrior pass:chain=${probe.ancestorSamples.joinToString(";")}")
                    FixtureTimingTrace.log("G61Probe", "sizeWrites bucket:count:bgSame:padSame:insets:insetsSame=" +
                        probe.sizeCalls.indices.joinToString(",") { i ->
                            "$i:${probe.sizeCalls[i]}:${probe.backgroundSame[i]}:${probe.paddingSame[i]}:${probe.insetsCalls[i]}:${probe.insetsSame[i]}"
                        })
                }
            }
        }
    }

    fun clear() {
        startupFrameProbe?.let { G61MeasureProbe.clearSession(it) }
        startupFrameProbe = null
    }

    inline fun measure(probe: StartupFrameProbe, widthSpec: Int, heightSpec: Int, measureRoot: () -> Unit) {
        if (probe.ancestorSamples.size < 8) {
            // These are prior measured sizes/bounds, not the ancestors' incoming measure specs.
            val chain = ArrayList<String>(8)
            var ancestor = root.parent
            while (ancestor is View && chain.size < 8) {
                val role = when {
                    ancestor.id == android.R.id.inputArea -> "inputArea"
                    ancestor is android.widget.FrameLayout -> "frame"
                    ancestor is androidx.constraintlayout.widget.ConstraintLayout -> "constraint"
                    else -> "view"
                }
                val params = ancestor.layoutParams
                chain += "$role:${ancestor.visibility}:${ancestor.windowVisibility}:${if (ancestor.isLayoutRequested) 1 else 0}:" +
                    "${ancestor.measuredWidth}x${ancestor.measuredHeight}:${ancestor.width}x${ancestor.height}:" +
                    "${params?.width ?: -999}x${params?.height ?: -999}"
                ancestor = ancestor.parent
            }
            probe.ancestorSamples += "${probe.measureCount}:" + chain.joinToString("|")
        }
        val start = android.os.SystemClock.elapsedRealtimeNanos()
        val cpuStart = android.os.Debug.threadCpuTimeNanos()
        val startMs = android.os.SystemClock.elapsedRealtime() - probe.startMs
        if (probe.measureFirstMs < 0) probe.measureFirstMs = startMs
        val sampleChildren = probe.measureCount < 8 && G61MeasureProbe.beginRoot(probe, probe.measureCount)
        try {
            measureRoot()
        } finally {
            val cpuEnd = android.os.Debug.threadCpuTimeNanos()
            val durationUs = (android.os.SystemClock.elapsedRealtimeNanos() - start) / 1_000L
            val cpuUs = if (cpuStart >= 0L && cpuEnd >= cpuStart) (cpuEnd - cpuStart) / 1_000L else -1L
            if (sampleChildren) G61MeasureProbe.endRoot(probe)
            probe.measureUs += durationUs
            probe.measureCount++
            if (probe.measureSamples.size < 8) probe.measureSamples += StartupMeasureSample(
                startMs, durationUs, cpuUs, widthSpec, heightSpec, root.measuredWidth, root.measuredHeight
            )
        }
    }
}
