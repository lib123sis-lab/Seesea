// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import org.fcitx.fcitx5.android.BuildConfig
import timber.log.Timber
import java.util.Locale
import java.util.concurrent.atomic.AtomicLongArray

/**
 * 114: hit/miss counters for the decoded artwork caches.
 *
 * The picker and the character packs both cache bitmaps by bytes, and a wrong budget shows up as
 * either a hot re-decode loop (budget too small) or as memory the process never gets back (budget
 * too large). A log line per [REPORT_EVERY] lookups, per cache kind, is enough to tell which one it
 * is without allocating per lookup or touching the caches themselves.
 *
 * Debug builds only: release builds pay one branch per lookup.
 */
object ArtworkCacheTelemetry {

    enum class Kind { STICKER, CHARACTER_POSE, CHARACTER_SHEET }

    private const val REPORT_EVERY = 512L

    private val hits = AtomicLongArray(Kind.entries.size)
    private val misses = AtomicLongArray(Kind.entries.size)
    private val nextReportAt = AtomicLongArray(Kind.entries.size)
    private val reportLock = Any()

    init {
        for (index in 0 until Kind.entries.size) nextReportAt.set(index, REPORT_EVERY)
    }

    fun hit(kind: Kind) = record(kind, hit = true)

    fun miss(kind: Kind) = record(kind, hit = false)

    fun hits(kind: Kind): Long = hits.get(kind.ordinal)

    fun misses(kind: Kind): Long = misses.get(kind.ordinal)

    /** One "kind hits/misses rate" line per known cache kind, for logs and bug reports. */
    fun snapshot(): String = Kind.entries.joinToString(separator = "; ") { kind ->
        val hitCount = hits(kind)
        val missCount = misses(kind)
        val total = hitCount + missCount
        val rate = if (total == 0L) 0.0 else hitCount * 100.0 / total
        String.format(Locale.US, "%s %d/%d %.1f%%", kind.name, hitCount, total, rate)
    }

    fun reset() = synchronized(reportLock) {
        for (index in 0 until Kind.entries.size) {
            hits.set(index, 0L)
            misses.set(index, 0L)
            nextReportAt.set(index, REPORT_EVERY)
        }
    }

    private fun record(kind: Kind, hit: Boolean) {
        val index = kind.ordinal
        if (hit) hits.incrementAndGet(index) else misses.incrementAndGet(index)
        if (!BuildConfig.DEBUG) return
        val total = hits.get(index) + misses.get(index)
        synchronized(reportLock) {
            if (total < nextReportAt.get(index)) return
            nextReportAt.set(index, total + REPORT_EVERY)
            Timber.d("artwork cache ${kind.name}: ${hits.get(index)} hits / $total lookups, ${percentage(index)}")
        }
    }

    private fun percentage(index: Int): String {
        val hitCount = hits.get(index)
        val total = hitCount + misses.get(index)
        val rate = if (total == 0L) 0.0 else hitCount * 100.0 / total
        return String.format(Locale.US, "%.1f%%", rate)
    }
}
