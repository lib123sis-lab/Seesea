// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSendProtocolTest {
    @Test fun clipboardFileDecisionUsesUtf8BytesIncludingEmoji() {
        val exact = "🌊".repeat(LocalSendProtocol.MAX_CLIPBOARD_BYTES / 4)
        assertFalse(LocalSendPeerPlatform.requiresTextFile(exact))
        assertTrue(LocalSendPeerPlatform.requiresTextFile(exact + "海"))
    }

    @Test fun resumeRequiresExplicitCapabilityAndPreservesLegacyTokens() {
        fun parse(extension: String) = requireNotNull(LocalSendProtocol.PrepareUploadResponse.parse(
            """{"sessionId":"s","files":{"a":"t"}$extension}"""))
        assertFalse(parse("").supportsResume)
        assertFalse(parse(""","seeseaResume":"true" """).supportsResume)
        val current = parse(""","seeseaResume":true""")
        assertTrue(current.supportsResume)
        assertEquals("t", current.fileTokens["a"])
    }


    private fun device(alias: String = "penguin") = LocalSendProtocol.Device(
        alias = alias,
        version = LocalSendProtocol.PROTOCOL_VERSION,
        deviceModel = "Pixel",
        deviceType = "mobile",
        fingerprint = "abc123",
        port = LocalSendProtocol.DEFAULT_PORT,
        protocol = "https",
        download = false,
        host = "192.168.1.5"
    )

    @Test
    fun deviceRoundTripsThroughJson() {
        val original = device()
        val parsed = LocalSendProtocol.Device.parse(original.registerJson(), original.host)
        assertNotNull(parsed)
        assertEquals(original.alias, parsed!!.alias)
        assertEquals(original.fingerprint, parsed.fingerprint)
        assertEquals(original.port, parsed.port)
        assertEquals(original.protocol, parsed.protocol)
        assertEquals(original.host, parsed.host)
    }

    @Test
    fun deviceWithoutFingerprintIsIgnored() {
        val text = """{"alias":"x","port":53317,"protocol":"https","host":"1.2.3.4"}"""
        assertNull(LocalSendProtocol.Device.parse(text, "1.2.3.4"))
    }

    @Test
    fun prepareUploadEncodesFilesByKey() {
        val request = LocalSendProtocol.PrepareUploadRequest(
            info = device(),
            files = mapOf(
                "a" to LocalSendProtocol.FileEntry("a", "one.bin", 3, path = "/tmp/one.bin"),
                "b" to LocalSendProtocol.FileEntry("b", "two.bin", 4)
            )
        )
        val json = request.json()
        assertTrue(json.contains("one.bin"))
        assertTrue(json.contains("two.bin"))
        assertTrue(json.contains("files"))
    }

    @Test
    fun prepareUploadResponseParsesTokens() {
        val text = """{"sessionId":"s1","files":{"a":{"token":"t1"},"b":{"token":"t2"}}}"""
        val parsed = LocalSendProtocol.PrepareUploadResponse.parse(text)
        assertNotNull(parsed)
        assertEquals("s1", parsed!!.sessionId)
        assertEquals("t1", parsed.fileTokens["a"])
        assertEquals("t2", parsed.fileTokens["b"])
    }

    @Test
    fun prepareUploadResponseRequiresSessionId() {
        assertNull(LocalSendProtocol.PrepareUploadResponse.parse("""{"files":{}}"""))
    }

    @Test
    fun uploadAcceptedMatchesProtocol() {
        // LocalSend answers `{"sessionId": "..."}` for an accepted file, or a body with fileId on failure.
        assertTrue(LocalSendProtocol.uploadAccepted("""{"sessionId":"s1"}"""))
        assertFalse(LocalSendProtocol.uploadAccepted("""{"fileId":"a"}"""))
    }

    @Test
    fun infoParsesOptionalFields() {
        val info = LocalSendProtocol.Info.parse(
            """{"alias":"pc","version":"2.1","fingerprint":"ff","port":53318,"protocol":"http","deviceType":"desktop"}"""
        )
        assertNotNull(info)
        assertEquals("pc", info!!.alias)
        assertEquals(53318, info.port)
        assertEquals("http", info.protocol)
        assertEquals("desktop", info.deviceType)
        assertNull(info.deviceModel)
    }
}
