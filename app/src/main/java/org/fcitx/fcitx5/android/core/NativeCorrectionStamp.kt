// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Only reuse a previously verified, unchanged persisted native configuration. */
internal object NativeCorrectionStamp {
    const val KEY = "verified_correction_stamp"
    private const val MAX_BYTES = 65536L

    fun compute(file: File, prefs: Map<String, *>, build: Int): String? {
        if (prefs["native_pairs"] !is Int) return null
        return try {
            val size = file.length()
            if (!file.isFile || size !in 1..MAX_BYTES) return null
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(4096)
                var left = size
                while (left > 0) {
                    val n = input.read(buffer)
                    if (n <= 0 || n > left) return null
                    md.update(buffer, 0, n)
                    left -= n
                }
                if (input.read() != -1) return null
            }
            val options = buildString {
                append('|').append(size).append('|').append(build)
                for (key in prefs.keys.sorted()) {
                    if (key.startsWith("typo_") || key.startsWith("native_")) {
                        val v = prefs[key]?.toString() ?: return null
                        append('|').append(key.length).append(':').append(key)
                        append('|').append(v.length).append(':').append(v)
                    }
                }
            }
            md.digest(options.toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
