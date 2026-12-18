/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import java.util.concurrent.atomic.AtomicLong

/**
 * Item 44: lightweight candidate-source counters.
 *
 * There is no telemetry backend in this app and adding one is out of scope, so "埋点" here means
 * an observable, dependency-free counter set. Logcat samples every [LOG_EVERY] renders and the
 * snapshot is exposed for diagnostics; no candidate text is ever recorded, only counts.
 */
object CandidateSourceStats {

    private const val LOG_EVERY = 25L

    private val renders = AtomicLong()
    private val localRenders = AtomicLong()
    private val localChips = AtomicLong()
    private val engineChips = AtomicLong()
    private val pinnedChips = AtomicLong()

    fun record(localCount: Int, engineCount: Int, pinnedCount: Int) {
        val render = renders.incrementAndGet()
        if (localCount > 0) localRenders.incrementAndGet()
        localChips.addAndGet(localCount.toLong())
        engineChips.addAndGet(engineCount.toLong())
        pinnedChips.addAndGet(pinnedCount.toLong())
        if (render % LOG_EVERY == 0L) {
            timber.log.Timber.d(
                "candidate source: renders=%d localRenders=%d local=%d engine=%d pinned=%d",
                render, localRenders.get(), localChips.get(), engineChips.get(), pinnedChips.get()
            )
        }
    }

    /** Counters for diagnostics/tests; keys are stable and contain no candidate content. */
    fun snapshot(): Map<String, Long> = mapOf(
        "renders" to renders.get(),
        "localRenders" to localRenders.get(),
        "localChips" to localChips.get(),
        "engineChips" to engineChips.get(),
        "pinnedChips" to pinnedChips.get()
    )
}
