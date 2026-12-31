// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** The keyboard can be interactive before warm-up publishes the correction lexicon. */
internal class CorrectionIndex {
    private val installed = CompletableDeferred<Unit>()

    @Volatile var current: CorrectionSearch? = null
        private set

    fun publish(search: CorrectionSearch?) {
        if (search != null) current = search
        installed.complete(Unit)
    }

    // Await only from the existing cancellable search job. Never stall key dispatch
    // or keep a failed warm-up alive for the rest of the editor session.
    suspend fun await(timeoutMillis: Long = 15_000L): CorrectionSearch? {
        current?.let { return it }
        withTimeoutOrNull(timeoutMillis) { installed.await() }
        return current
    }
}
