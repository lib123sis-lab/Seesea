// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import androidx.annotation.Keep

/** Only accepts the verified Hy-MT2-1.8B-1.25Bit model, not generic GGUF files. */
@Keep
object HyNative {
    private val library = lazy { System.loadLibrary("seesea_hy") }
    private var sequence = 0L
    @Volatile private var active = 0L

    private var listener: ((String) -> Unit)? = null

    /** Called synchronously on the inference thread, strictly between start and return. */
    @Keep
    private fun publish(bytes: ByteArray) {
        val text = bytes.decodeToString(throwOnInvalidSequence = true).trimStart()
        if (text.isNotEmpty()) listener?.invoke(text)
    }

    @Synchronized
    fun translate(fd: Int, offset: Long, prompt: String, current: () -> Boolean = { true },
                  parallelism: Int = 3, onPartial: (String) -> Unit = {}): String {
        check(active == 0L)
        val ticket = ++sequence
        library.value
        listener = onPartial
        active = ticket
        try {
            // Publish the ticket before checking the epoch. Cancellation during the
            // first library load would otherwise miss the ticket and run a stale request.
            if (!current()) throw java.util.concurrent.CancellationException()
            return infer(prompt.encodeToByteArray(), ticket, fd, offset, parallelism)
                .decodeToString(throwOnInvalidSequence = true).trim()
        } finally {
            active = 0L
            listener = null
        }
    }

    fun cancel() {
        val ticket = active
        if (ticket != 0L) {
            stop(ticket)
        }
    }

    @Synchronized
    fun release() {
        if (active == 0L && library.isInitialized()) unload()
    }

    private external fun infer(prompt: ByteArray, ticket: Long, fd: Int, offset: Long, parallelism: Int): ByteArray
    private external fun stop(ticket: Long)
    private external fun unload()
}
