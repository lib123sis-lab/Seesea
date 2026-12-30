// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.daemon

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.fcitx.fcitx5.android.data.backup.NativeRestorePause

/** A ready engine can run in the caller's context without scheduling a startup check on IO.
 * Startup or restore may race a wakeup, so admission is always rechecked under the daemon lock.
 * The permit covers the complete suspending call, but the lock only covers admission. */
internal suspend inline fun <T> withReadyEngine(
    tryEnter: () -> NativeRestorePause.CallPermit?,
    awaitReady: () -> Unit,
    operation: () -> T
): T {
    while (true) {
        currentCoroutineContext().ensureActive()
        val permit = tryEnter()
        if (permit == null) {
            awaitReady()
            continue
        }
        try {
            currentCoroutineContext().ensureActive()
            return operation()
        } finally {
            permit.close()
        }
    }
}
