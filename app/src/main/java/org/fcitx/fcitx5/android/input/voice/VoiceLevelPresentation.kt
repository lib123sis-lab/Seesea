// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import java.util.Locale

/** Formats the existing normalized meter without amplifying the measured signal. */
internal object VoiceLevelPresentation {
    fun percent(level: Float, locale: Locale): String {
        if (!level.isFinite() || level <= 0f) return "0"
        val value = level.coerceAtMost(1f) * 100f
        return when {
            value < 0.1f -> "<" + String.format(locale, "%.1f", 0.1f)
            value < 1f -> String.format(locale, "%.1f", value)
            else -> value.toInt().toString()
        }
    }
}
