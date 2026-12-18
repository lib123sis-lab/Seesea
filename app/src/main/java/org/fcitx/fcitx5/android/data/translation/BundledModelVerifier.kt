// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/**
 * For a single immutable APK entry only. Retain the SHA state across superseded drafts
 * without retaining a descriptor, Context, prompt or model bytes. Calls run off main.
 */
internal class BundledModelVerifier(private val size: Long, private val sha256: String) {
    private val digest = MessageDigest.getInstance("SHA-256")
    private var consumed = 0L
    private var verified = false

    @Synchronized
    fun verify(current: () -> Boolean, open: () -> InputStream) {
        if (verified) return
        if (!current()) throw CancellationException()
        try {
            open().use { input ->
                var remaining = consumed
                while (remaining > 0) {
                    if (!current()) throw CancellationException()
                    val skipped = input.skip(remaining)
                    if (skipped <= 0 || skipped > remaining) throw IOException("Invalid model offset")
                    remaining -= skipped
                }
                val buffer = ByteArray(128 * 1024)
                while (consumed < size) {
                    if (!current()) throw CancellationException()
                    val count = input.read(buffer)
                    if (count <= 0 || count > size - consumed) throw IOException("Invalid model length")
                    digest.update(buffer, 0, count)
                    consumed += count
                }
                if (input.read() != -1 || digest.digest().joinToString("") { "%02x".format(it) } != sha256)
                    throw IOException("Invalid bundled model")
            }
            verified = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            digest.reset()
            consumed = 0L
            throw failure
        }
    }
}
