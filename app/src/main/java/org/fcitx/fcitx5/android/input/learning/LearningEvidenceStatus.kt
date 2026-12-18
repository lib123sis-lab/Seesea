// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.learning

import org.fcitx.fcitx5.android.data.learning.CorrectionLearning

/** Diagnostic counts only: no words, context hashes, editor snapshots or service references. */
internal object LearningEvidenceStatus {
    enum class Persistence { NOT_STARTED, LOADING, LOCAL, MEMORY_ONLY, PAUSED, WAITING_RESTORE }
    data class State(val persistence: Persistence = Persistence.NOT_STARTED, val records: Int = 0,
        val retracted: Int = 0, val nativeApplied: Int = 0, val nativePending: Int = 0, val pendingWrite: Boolean = false, val observing: Boolean = false, val nativePaused: Boolean = false)
    private var owner = 0L
    private var state = State()
    private const val RECENT_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

    @Synchronized fun attach(): Long { owner++; state = State(Persistence.LOADING); return owner }
    @Synchronized fun publish(token: Long, model: CorrectionLearning, persistence: Persistence,
        pendingWrite: Boolean, observing: Boolean, nativePaused: Boolean = false) {
        if (token != owner) return
        state = State(persistence, model.recentRecordCount(System.currentTimeMillis(), RECENT_WINDOW_MS), model.retractedCount(), model.appliedNativeCount(), model.pendingNativeCount(), pendingWrite, observing, nativePaused)
    }
    @Synchronized fun snapshot() = state
}
