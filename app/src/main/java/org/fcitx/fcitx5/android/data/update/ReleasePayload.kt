// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

internal object ReleasePayload {
    const val LIMIT = 1024 * 1024
    const val RELEASE_LIMIT = 16 * 1024
    class Oversized : IOException("Oversized metadata")

    inline fun read(input: InputStream, limit: Int = LIMIT, active: () -> Unit): String {
        val bytes = java.io.ByteArrayOutputStream()
        input.use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                active()
                val count = stream.read(buffer)
                if (count < 0) break
                if (count > limit - bytes.size()) throw Oversized()
                bytes.write(buffer, 0, count)
            }
        }
        return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    }
}
