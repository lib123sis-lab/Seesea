// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import java.util.EnumSet
import java.util.concurrent.atomic.AtomicLong

/** Main-thread milestones. The callback receives durations and enums only, never ASR payloads. */
internal class VoiceStartupTiming(
    private val clock: () -> Long,
    private val emit: (Event) -> Unit
) {
    enum class Stage { PANEL, CAPTURE, MODEL, FIRST_RESULT }
    enum class Source { COLD, PREWARMED, REUSED }
    enum class Frame { COMMITTED, DRAWN, ALREADY_VISIBLE }
    data class Event(val id: Long, val stage: Stage, val ms: Long, val model: Source?, val frame: Frame?)

    private companion object {
        // Process-local correlation only. No editor, account or persisted identifier.
        val ids = AtomicLong()
    }

    private var active: Request? = null

    fun begin(requestedAt: Long = 0L): Request {
        val now = clock()
        return Request(requestedAt.takeIf { it in 1L..now } ?: now).also { active = it }
    }

    fun cancel() { active = null }

    inner class Request internal constructor(private val start: Long) {
        private val id = ids.incrementAndGet()
        private val seen = EnumSet.noneOf(Stage::class.java)
        val current get() = active === this

        fun visible(frame: Frame) = mark(Stage.PANEL, frame = frame)
        fun captureReady() = mark(Stage.CAPTURE)
        fun modelReady(source: Source) = mark(Stage.MODEL, model = source)
        fun result(nonEmpty: Boolean) {
            if (nonEmpty) mark(Stage.FIRST_RESULT)
        }

        // Each stage measures from the explicit request. Capture and model preparation overlap.
        private fun mark(stage: Stage, model: Source? = null, frame: Frame? = null) {
            if (!current || !seen.add(stage)) return
            emit(Event(id, stage, (clock() - start).coerceAtLeast(0), model, frame))
        }
    }
}
