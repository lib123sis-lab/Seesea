package org.fcitx.fcitx5.android.input.keyboard

import android.os.Debug
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace
import org.fcitx.fcitx5.android.BuildConfig

/** Fixture-only, paired measurements; never records candidate or editor content. */
internal class NineKeyLocalProbe private constructor(val id: Int) {
    private val wallStart = System.nanoTime()
    private val cpuStart = Debug.threadCpuTimeNanos()
    private var wallPrevious = wallStart
    private var cpuPrevious = cpuStart
    private val phases = StringBuilder()

    fun mark(phase: String) {
        val wall = System.nanoTime()
        val cpu = Debug.threadCpuTimeNanos()
        phases.append(' ').append(phase).append('=')
            .append((wall - wallPrevious) / 1000).append(':')
            .append((cpu - cpuPrevious) / 1000)
        wallPrevious = wall
        cpuPrevious = cpu
    }

    fun finish() {
        val wall = System.nanoTime()
        val cpu = Debug.threadCpuTimeNanos()
        FixtureTimingTrace.log("G63Probe", "id=$id totalUs=${(wall - wallStart) / 1000}:${(cpu - cpuStart) / 1000}$phases")
    }

    companion object {
        private const val LIMIT = 256
        private var nextId = 0

        /** Called only on the keyboard's main thread. */
        fun start(packageName: String?): NineKeyLocalProbe? {
            if (!BuildConfig.DEBUG || packageName != "org.fcitx.v058fixture" || nextId >= LIMIT) return null
            return NineKeyLocalProbe(++nextId)
        }
    }
}
