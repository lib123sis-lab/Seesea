// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal object LocalSendPayload {
    private val STAGED = Regex("^send-(\\d{13})-(.+)$")
    fun hasStagingPrefix(file: File) = STAGED.matches(file.name)

    /** The name the receiver should see: strip the staging prefix from a cache copy. */
    fun displayName(file: File): String {
        val match = STAGED.matchEntire(file.name) ?: return file.name
        return match.groupValues[2].takeIf { it.isNotBlank() } ?: file.name
    }

    /** The progress callback also checks cancellation. Never swallow its exception. */
    fun write(input: InputStream, output: OutputStream, total: Long, progress: (Long) -> Unit) {
        require(total >= 0)
        val buffer = ByteArray(64 * 1024)
        var sent = 0L
        while (sent < total) {
            val read = input.read(buffer, 0, minOf(total - sent, buffer.size.toLong()).toInt())
            if (read <= 0) throw EOFException("Upload source ended early")
            output.write(buffer, 0, read)
            sent += read
            progress(sent)
        }
        output.flush()
    }
}
