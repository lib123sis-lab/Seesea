/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input

import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace

import android.os.Debug
import android.os.SystemClock
import android.view.View.MeasureSpec
import java.util.IdentityHashMap

/** Aggregates only inside an explicitly armed fixture root measurement on the UI thread. */
internal object G61MeasureProbe {
    var active = false
        private set
    private var pass = 0
    private var keyDepth = 0
    private class KeySpecs(var width: Int, var height: Int, var lastPass: Int)
    private const val MAX_KEYS = 128
    private var session: Any? = null
    private val keySpecs = IdentityHashMap<Any, KeySpecs>()
    private val specPairs = LinkedHashMap<Long, Int>()
    private const val MAX_SPEC_PAIRS = 16
    private var specPairOverflow = 0
    private var uniqueTracked = 0
    private var first = 0
    private var same = 0
    private var changed = 0
    private var requested = 0
    private var overflow = 0
    private var cpuKnown = true
    private var baseCount = 0
    private var baseWall = 0L
    private var baseCpu = 0L
    private data class RowSample(
        val index: Int,
        val width: Int,
        val height: Int,
        val measuredWidth: Int,
        val measuredHeight: Int,
        val wallUs: Long,
        val cpuUs: Long
    )
    private const val MAX_ROW_SAMPLES = 24
    private val rows = ArrayList<RowSample>(MAX_ROW_SAMPLES)
    private var rowOverflow = 0
    private var keyCount = 0
    private var keyWall = 0L
    private var keyCpu = 0L
    // One, two and three-or-more children distinguish typical key-face complexity.
    private val appearanceCount = IntArray(4)
    private val exactAppearanceCount = IntArray(4)
    private val appearanceWall = LongArray(4)
    private val appearanceCpu = LongArray(4)
    private var textCount = 0
    private var textWall = 0L
    private var textCpu = 0L

    fun beginSession(owner: Any) {
        active = false
        keyDepth = 0
        keySpecs.clear()
        specPairs.clear()
        session = owner
    }

    fun clearSession(owner: Any) {
        if (session !== owner) return
        active = false
        keyDepth = 0
        keySpecs.clear()
        specPairs.clear()
        session = null
    }

    fun beginRoot(owner: Any, passIndex: Int): Boolean {
        if (session !== owner) return false
        pass = passIndex
        keyDepth = 0
        uniqueTracked = 0
        first = 0
        same = 0
        changed = 0
        requested = 0
        overflow = 0
        specPairs.clear()
        specPairOverflow = 0
        cpuKnown = true
        baseCount = 0
        baseWall = 0L
        baseCpu = 0L
        rows.clear()
        rowOverflow = 0
        keyCount = 0
        keyWall = 0L
        keyCpu = 0L
        appearanceCount.fill(0)
        exactAppearanceCount.fill(0)
        appearanceWall.fill(0)
        appearanceCpu.fill(0)
        textCount = 0
        textWall = 0L
        textCpu = 0L
        active = true
        return true
    }

    fun endRoot(owner: Any) {
        if (session !== owner) return
        active = false
        FixtureTimingTrace.log("G61Probe", "childMeasure pass=$pass nested=1 cpuKnown=${if (cpuKnown) 1 else 0} " +
            "base=$baseCount:${baseWall / 1000}:${baseCpu / 1000} " +
            "key=$keyCount:${keyWall / 1000}:${keyCpu / 1000} " +
            "text=$textCount:${textWall / 1000}:${textCpu / 1000}")
        FixtureTimingTrace.log("G61Probe", "keySpecs pass=$pass trackedUnique=$uniqueTracked first=$first " +
            "same=$same changed=$changed requested=$requested overflow=$overflow")
        val pairs = specPairs.entries.joinToString(",") { (pair, count) ->
            "${describeSpec((pair shr 32).toInt())}:${describeSpec(pair.toInt())}=$count"
        }
        FixtureTimingTrace.log("G61Probe", "keySpecPairs pass=$pass overflow=$specPairOverflow pairs=$pairs")
        val rowDetails = rows.joinToString(",") { row ->
            "${row.index}:${describeSpec(row.width)}:${describeSpec(row.height)}:" +
                "${row.measuredWidth}x${row.measuredHeight}:${row.wallUs}:${row.cpuUs}"
        }
        FixtureTimingTrace.log("G61Probe", "rowMeasures pass=$pass overflow=$rowOverflow rows=$rowDetails")
        val faces = appearanceCount.indices.joinToString(",") { group ->
            "$group:${appearanceCount[group]}:${exactAppearanceCount[group]}:" +
                "${appearanceWall[group] / 1000}:${appearanceCpu[group] / 1000}"
        }
        FixtureTimingTrace.log("G61Probe", "appearanceMeasure pass=$pass childCount:count:dualExact:wallUs:cpuUs=$faces")
    }

    private fun describeSpec(spec: Int): String {
        val mode = when (MeasureSpec.getMode(spec)) {
            MeasureSpec.EXACTLY -> "E"
            MeasureSpec.AT_MOST -> "A"
            else -> "U"
        }
        return mode + MeasureSpec.getSize(spec)
    }

    fun wall(): Long = SystemClock.elapsedRealtimeNanos()
    fun cpu(): Long = Debug.threadCpuTimeNanos()
    private fun cpuDuration(start: Long, end: Long): Long {
        if (start >= 0 && end >= start) return end - start
        cpuKnown = false
        return 0L
    }

    fun baseEnd(wallStart: Long, cpuStart: Long) {
        baseWall += wall() - wallStart
        baseCpu += cpuDuration(cpuStart, cpu())
        baseCount++
    }
    fun rowEnd(
        index: Int,
        width: Int,
        height: Int,
        measuredWidth: Int,
        measuredHeight: Int,
        wallStart: Long,
        cpuStart: Long
    ) {
        val wallUs = (wall() - wallStart) / 1000
        val cpuUs = cpuDuration(cpuStart, cpu()) / 1000
        if (rows.size == MAX_ROW_SAMPLES) {
            rowOverflow++
            return
        }
        rows.add(RowSample(index, width, height, measuredWidth, measuredHeight, wallUs, cpuUs))
    }

    fun keyBegin(key: Any, width: Int, height: Int, layoutRequested: Boolean) {
        keyDepth++
        if (layoutRequested) requested++
        val pair = (width.toLong() shl 32) or (height.toLong() and 0xffffffffL)
        val count = specPairs[pair]
        if (count != null) specPairs[pair] = count + 1
        else if (specPairs.size < MAX_SPEC_PAIRS) specPairs[pair] = 1
        else specPairOverflow++
        val prior = keySpecs[key]
        if (prior == null) {
            if (keySpecs.size >= MAX_KEYS) {
                overflow++
                return
            }
            keySpecs[key] = KeySpecs(width, height, pass)
            first++
            uniqueTracked++
            return
        }
        if (prior.lastPass != pass) uniqueTracked++
        if (prior.width == width && prior.height == height) same++ else changed++
        prior.width = width
        prior.height = height
        prior.lastPass = pass
    }
    fun keyEnd(wallStart: Long, cpuStart: Long) {
        keyWall += wall() - wallStart
        keyCpu += cpuDuration(cpuStart, cpu())
        keyCount++
        keyDepth--
    }
    fun inKey(): Boolean = active && keyDepth > 0

    fun appearanceEnd(children: Int, widthSpec: Int, heightSpec: Int, wallStart: Long, cpuStart: Long) {
        val wallDuration = wall() - wallStart
        val cpuElapsed = cpuDuration(cpuStart, cpu())
        val group = children.coerceAtMost(appearanceCount.lastIndex)
        appearanceCount[group]++
        if (MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY
        ) {
            exactAppearanceCount[group]++
        }
        appearanceWall[group] += wallDuration
        appearanceCpu[group] += cpuElapsed
    }

    fun textEnd(wallStart: Long, cpuStart: Long) {
        textWall += wall() - wallStart
        textCpu += cpuDuration(cpuStart, cpu())
        textCount++
    }
}
