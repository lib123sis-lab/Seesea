// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

/** Independent of the Android clipboard service so backup inspection cannot start it. */
internal object ClipboardRetention {
    const val DEFAULT_HOURS = 1
    const val HOURS_PER_DAY = 24
    val options = intArrayOf(DEFAULT_HOURS, 3, 12, HOURS_PER_DAY, 3 * HOURS_PER_DAY, 7 * HOURS_PER_DAY, 30 * HOURS_PER_DAY)

    /** Never round a removed slider position down and silently shorten its retention window. */
    fun normalize(hours: Int): Int = options.firstOrNull { it >= hours } ?: options.last()

    // Clamp before multiplying. Missing days and the old five-minute sentinel use the default.
    fun fromDays(days: Int): Int = normalize(days.coerceIn(0, options.last() / HOURS_PER_DAY) * HOURS_PER_DAY)

    fun windowMillis(hours: Int): Long = hours * 3_600_000L

    /** Keep retired choices readable without accepting arbitrary hours from an archive. */
    fun fromBackup(hours: Int): Int? = when (hours) {
        in options -> hours
        2, 6, 18 -> normalize(hours)
        else -> null
    }
}
