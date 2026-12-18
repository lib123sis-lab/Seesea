/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

internal object VocabularySearch {
    /** Binary search the shared unsigned UTF-8 vocabulary. Call under the reader lock.
     * Compare only the common prefix. File-backed readers can reuse a small buffer. */
    inline fun find(
        offsets: IntArray, probe: ByteArray, comparePrefix: (start: Int, count: Int) -> Int
    ): Int {
        var low = 0
        var high = offsets.size - 2
        while (low <= high) {
            val mid = (low + high) ushr 1
            val start = offsets[mid]
            val end = offsets[mid + 1]
            if (start < 0 || end < start || end > offsets.last()) return -1
            val size = end - start
            val difference = comparePrefix(start, minOf(size, probe.size))
            val order = if (difference != 0) difference else size.compareTo(probe.size)
            when {
                order < 0 -> low = mid + 1
                order > 0 -> high = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    inline fun comparePrefixBytes(probe: ByteArray, count: Int, at: (Int) -> Byte): Int {
        for (i in 0 until count) {
            val diff = (at(i).toInt() and 255) - (probe[i].toInt() and 255)
            if (diff != 0) return diff
        }
        return 0
    }
}
