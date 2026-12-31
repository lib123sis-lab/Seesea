// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class ReleasePayloadTest {
    @Test fun signedFeedHasItsOwnByteLimitAndStrictUtf8() {
        val limit = ReleasePayload.RELEASE_LIMIT
        val input = "海".repeat(limit / 3)
        assertEquals(input, ReleasePayload.read(input.byteInputStream(), limit) {})
        assertThrows(IOException::class.java) {
            ReleasePayload.read((input + "海").byteInputStream(), limit) {}
        }
        assertThrows(IOException::class.java) {
            ReleasePayload.read(byteArrayOf(0xc3.toByte(), 0x28).inputStream()) {}
        }
    }

    @Test fun extendedPlanAndReleaseListingAreStillBounded() {
        for (size in listOf(245878,254927,262145,420000)) {
            val bytes = ByteArray(size) { 65 }
            assertEquals(size, ReleasePayload.read(bytes.inputStream()) {}.length)
        }
        assertThrows(IOException::class.java) {
            ReleasePayload.read(ByteArray(2100000).inputStream()) {}
        }
        var calls=0
        assertThrows(IllegalStateException::class.java) {
            ReleasePayload.read(ByteArray(40000).inputStream()) { check(++calls < 2) }
        }
    }
}
