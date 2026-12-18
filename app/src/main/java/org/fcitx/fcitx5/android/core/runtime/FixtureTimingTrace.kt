/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core.runtime

import android.os.Build
import android.os.Trace
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

/** Mirrors fixture-only timing records into an opt-in Android system trace. */
internal object FixtureTimingTrace {
    private val sequence = AtomicInteger()

    fun isEnabled(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Trace.isEnabled()

    fun log(tag: String, message: String) {
        Log.i(tag, message)
        if (!isEnabled()) return
        val id = sequence.incrementAndGet()
        // Android trace section names are limited to 127 characters.
        for (offset in message.indices step 96) {
            Trace.beginSection("v058 $tag $id $offset ${message.substring(offset, minOf(offset + 96, message.length))}")
            Trace.endSection()
        }
    }
}
