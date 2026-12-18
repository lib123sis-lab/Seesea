/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.theme

import android.os.SystemClock
import timber.log.Timber

/**
 * Records bundled resources that could not be loaded, so every fallback goes through one place.
 *
 * Stickers, themes and character artwork are shipped inside the APK; when a file is missing the
 * keyboard must degrade to a visible placeholder instead of drawing a blank key or crashing. The
 * policy only remembers each broken resource once (a picker page re-binds on every swipe, and the
 * same missing file must not flood the log), while [last] always points at the newest failure for
 * a diagnostics screen to read.
 */
object MissingAssetPolicy {

    enum class Kind(val label: String) {
        STICKER("sticker"),
        THEME("theme"),
        CHARACTER_ART("character artwork"),
        VOICE_MODEL("voice model"),
        DICTIONARY("dictionary"),
    }

    data class Report(val kind: Kind, val detail: String, val atUptimeMs: Long)

    private const val MaxRemembered = 64
    private val seen = LinkedHashSet<String>(MaxRemembered)

    @Volatile
    var last: Report? = null
        private set

    /**
     * Records [detail] for [kind] and returns true the first time this caller sees it, so the
     * caller can show a one-off message without spamming the user on every re-bind.
     */
    fun report(kind: Kind, detail: String): Boolean {
        val first = synchronized(seen) {
            if ("${kind.name}|$detail" in seen) {
                false
            } else {
                if (seen.size >= MaxRemembered) seen.remove(seen.first())
                seen.add("${kind.name}|$detail")
                true
            }
        }
        last = Report(kind, detail, SystemClock.elapsedRealtime())
        if (first) Timber.w("Missing %s asset: %s", kind.label, detail)
        return first
    }

    fun isReported(kind: Kind, detail: String): Boolean =
        synchronized(seen) { "${kind.name}|$detail" in seen }

    fun clear() {
        synchronized(seen) { seen.clear() }
        last = null
    }
}
