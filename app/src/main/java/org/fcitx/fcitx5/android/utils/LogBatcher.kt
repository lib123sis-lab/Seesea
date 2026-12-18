// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

/**
 * PWR-5: batch diagnostic lines so a burst of events does not fsync for every line.
 * The sink is called on the caller's thread; callers keep it cheap (append to a file stream).
 */
class LogBatcher(private val maxLines: Int = 64, private val sink: (List<String>) -> Unit) {

    private val pending = ArrayList<String>(maxLines)

    fun append(line: String) {
        if (pending.size >= maxLines) flush()
        pending += line
    }

    fun flush() {
        if (pending.isEmpty()) return
        sink(pending.toList())
        pending.clear()
    }

    val queued: Int get() = pending.size
}