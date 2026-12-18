// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSendFingerprintTest {

    @Test
    fun hexEncodesTwoDigitsPerByte() {
        assertEquals("00ff10", LocalSendFingerprint.hex(byteArrayOf(0x00, 0xff.toByte(), 0x10)))
    }

    @Test
    fun generatedFingerprintIsSha256Hex() {
        val value = LocalSendFingerprint.generate()
        assertEquals(64, value.length)
        assertTrue(value.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun generatedFingerprintsDiffer() {
        assertTrue(LocalSendFingerprint.generate() != LocalSendFingerprint.generate())
    }

    @Test
    fun derFingerprintMatchesKnownDigest() {
        assertEquals(
            "9f64a747e1b97f131fabb6b447296c9b6f0201e79fb3c5356e6c77e89b6a806a",
            LocalSendFingerprint.ofDer(byteArrayOf(1, 2, 3, 4))
        )
    }
}
