// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

/** Start on the first byte so that picker staging and the receiver's approval do not skew ETA. */
internal class TransferRate {
    data class Sample(val bytesPerSecond: Long, val secondsLeft: Long)

    private var current = -1
    private var start = -1L
    private var previousBytes = 0L
    private var speed = 0.0

    fun sample(index: Int, bytes: Long, total: Long, now: Long): Sample? {
        if (bytes <= 0 || bytes >= total) {
            start = -1L
            return null
        }
        if (index != current || start < 0 || bytes < previousBytes || now < start) {
            current = index
            start = now
            previousBytes = bytes
            speed = 0.0
            return null
        }
        val elapsed = now - start
        if (elapsed >= 500) {
            val measured = (bytes - previousBytes) * 1000.0 / elapsed
            speed = if (speed == 0.0) measured else 0.6 * speed + 0.4 * measured
            previousBytes = bytes
            start = now
        }
        if (speed < 1.0) return null
        return Sample(speed.toLong(), kotlin.math.ceil((total - bytes) / speed).toLong())
    }
}
