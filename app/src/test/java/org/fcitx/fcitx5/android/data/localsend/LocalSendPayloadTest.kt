// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class LocalSendPayloadTest {
    @Test fun sessionsRetainEveryFileInOrder() {
        fun sample(bytes: Long) = object : java.io.File("sample") {
            override fun length() = bytes
        }
        val tiny = List(17) { sample(1) }
        assertEquals(listOf(0..16), LocalSendSender.sessions(tiny))
        assertEquals(listOf(0..16, 17..17, 18..34),
            LocalSendSender.sessions(tiny + sample(LocalSendProtocol.SESSION_BYTES) + tiny))
        val huge = List(20000) { sample(1) }
        assertEquals(huge.indices.toList(), LocalSendSender.sessions(huge).flatMap { it.toList() })
    }

    @Test fun cancellationStopsBeforeNextChunk() {
        val out = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            LocalSendPayload.write(ByteArray(2500000).inputStream(), out, 2500000) { throw IOException("stop") }
        }
        assertEquals(65536, out.size())
    }

    @Test fun onlySendDeclaredBytesAndRejectTruncation() {
        val out = ByteArrayOutputStream()
        val bytes = ByteArray(2500000) { it.toByte() }
        LocalSendPayload.write(bytes.inputStream(), out, 2499999) {}
        assertArrayEquals(bytes.copyOf(2499999), out.toByteArray())
        assertThrows(EOFException::class.java) {
            LocalSendPayload.write(bytes.inputStream(), out, 2500001) {}
        }
    }
}
