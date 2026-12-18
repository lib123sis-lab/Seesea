// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

/** Only UI delivery is limited. Cancellation is still checked on every write. */
internal class TransferProgressPulse {
    private var current = -1
    private var next = 0L

    fun shouldReport(fileIndex: Int, sent: Long, total: Long, nowMs: Long): Boolean {
        if (current == fileIndex && sent < total && nowMs < next) return false
        current = fileIndex
        next = nowMs + 100L
        return true
    }
}
