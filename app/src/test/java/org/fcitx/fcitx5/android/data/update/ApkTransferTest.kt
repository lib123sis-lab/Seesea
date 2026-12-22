// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApkTransferTest {
    @get:Rule val folder = TemporaryFolder()
    private val bytes = ByteArray(315) { it.toByte() }
    private val asset = ReleaseTransport.Release("test", bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, "")
    private val routes = listOf("a", "b", "c", "d")

    @Test fun failedFallbackKeepsResumableRanges() = runBlocking {
        val file = folder.newFile().apply { writeText("partial") }
        val state = File(file.path + ".resume").apply { writeBytes(byteArrayOf(1, 0)) }
        val failed = runCatching { ApkTransfer.fallback(file, 32) {
            it.writeText("incomplete")
            throw IOException()
        } }
        assertTrue(failed.isFailure)
        assertEquals("partial", file.readText())
        assertArrayEquals(byteArrayOf(1, 0), state.readBytes())
        ApkTransfer.fallback(file, 32) { it.writeText("verified") }
        assertEquals("verified", file.readText())
        assertFalse(state.exists())
    }

    @Test fun refusesWrongOrIgnoredRange() {
        ApkTransfer.checkRange(206, "bytes 8-11/20", 8, 4, 20)
        for ((code, header) in listOf(200 to null, 206 to "bytes 0-3/20", 206 to "bytes 8-11/22"))
            assertTrue(runCatching { ApkTransfer.checkRange(code, header, 8, 4, 20) }.exceptionOrNull() is IOException)
    }

    @Test fun parallelFailoverAndLastShortRange() = runBlocking {
        val file = folder.newFile()
        var active = 0
        var peak = 0
        var failures = 0
        val events = mutableListOf<Int>()
        ApkTransfer.segmented(asset, file, routes, 32, { _, n -> events.add(n) }) { route, offset, len, _ ->
            active++
            peak = maxOf(peak, active)
            delay(1)
            active--
            if (route == "a") { failures++; throw IOException() }
            bytes.copyOfRange(offset.toInt(), offset.toInt() + len)
        }
        assertTrue(failures > 0)
        assertEquals(4, peak)
        assertEquals(100, events.last())
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun resumeAndRejectTampering() = runBlocking {
        val file = folder.newFile()
        val state = File(file.path + ".resume")
        file.writeBytes(bytes)
        state.writeBytes(byteArrayOf(1, 1, 0, 0))
        val offsets = mutableSetOf<Long>()
        ApkTransfer.segmented(asset, file, routes, 100, { _, _ -> }) { _, offset, len, _ ->
            offsets.add(offset)
            bytes.copyOfRange(offset.toInt(), offset.toInt() + len)
        }
        assertEquals(setOf(200L, 300L), offsets)
        assertFalse(state.exists())
        val result = runCatching {
            ApkTransfer.segmented(asset, file, routes, 100, { _, _ -> }) { _, _, len, _ -> ByteArray(len) }
        }
        assertTrue(result.exceptionOrNull() is IOException)
        assertFalse(file.exists())
    }
}
