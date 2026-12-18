// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BundledModelVerifierTest {
    private val bytes = ByteArray(300_000) { (it * 13).toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val verifier = BundledModelVerifier(bytes.size.toLong(), hash)

    @Test fun cancellationResumesWithoutRereadingThePrefixOrHoldingTheStream() {
        var total = 0
        var closes = 0
        fun open() = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int) =
                super.read(b, off, len).also { if (it > 0) total += it }
            override fun close() { closes++; super.close() }
        }
        assertThrows(CancellationException::class.java) { verifier.verify({ total == 0 }, ::open) }
        assertEquals(1, closes)
        assertEquals(128 * 1024, total)
        verifier.verify({ true }, ::open)
        assertEquals(2, closes)
        assertEquals(bytes.size, total)
        verifier.verify({ true }) { error("second bind must reuse verification") }
    }

    @Test fun wrongBytesOrSizeNeverMarkTheAssetVerified() {
        for (bad in listOf(bytes.copyOf(123), bytes + 1.toByte(), bytes.clone().apply { this[0] = 99 })) {
            assertThrows(IOException::class.java) { verifier.verify({ true }) { bad.inputStream() } }
        }
        verifier.verify({ true }) { bytes.inputStream() }
    }

    @Test fun corruptRemainingChunkAfterCancellationFailsAndAllowsAnEntireNewCheck() {
        var count = 0
        assertThrows(CancellationException::class.java) {
            verifier.verify({ ++count <= 2 }) { bytes.inputStream() }
        }
        assertThrows(IOException::class.java) {
            verifier.verify({ true }) { bytes.clone().apply { this[lastIndex] = 44 }.inputStream() }
        }
        verifier.verify({ true }) { bytes.inputStream() }
    }
}
