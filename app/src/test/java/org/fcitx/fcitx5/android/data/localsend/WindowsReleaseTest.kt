// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import org.fcitx.fcitx5.android.data.update.ReleaseTransport
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WindowsReleaseTest {
    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test fun verifiesBeforeKeepingFile() = runBlocking {
        val file = Files.createTempFile("release", ".part").toFile()
        try {
            for (payload in listOf("ab", "abcd", "abd")) {
                try {
                    ReleaseTransport.verifiedCopy(payload.byteInputStream(), file, 3L, digest) {}
                    fail(payload)
                } catch (_: IOException) {
                    assertFalse(file.exists())
                }
            }
            ReleaseTransport.verifiedCopy("abc".byteInputStream(), file, 3L, digest) {}
            assertEquals("abc", file.readText())
        } finally {
            file.delete()
        }
    }

    @Test fun cancellationRemovesPartialFile() = runBlocking {
        val file = Files.createTempFile("release", ".part").toFile()
        try {
            ReleaseTransport.verifiedCopy("abc".byteInputStream(), file, 3L, digest) { throw CancellationException() }
            fail()
        } catch (_: CancellationException) {
            assertFalse(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test fun followsNewVersionsAndRejectsInvalidAssets() {
        val root = "https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download"
        val name = "Seesea-v0.71.1-Windows-x64.exe"
        val url = "$root/v0.71.1/$name"
        val asset = """{"name":"$name","size":123,"state":"uploaded","digest":"sha256:$digest","browser_download_url":"$url"}"""
        val body = """{"tag_name":"v0.71.1","draft":false,"prerelease":false,"assets":[$asset],"extra":1}"""
        val release = WindowsRelease.parse(body)
        assertEquals(name, release.name)
        val stable = "Seesea-Windows-x64.exe"
        assertEquals(stable, WindowsRelease.parse(body.replace(name, stable)).name)
        assertEquals(url, release.urls.last())
        assertEquals(digest, release.sha256)
        assertEquals(123L, release.size)
        for (invalid in listOf(
            body.replace("false", "true"), body.replace("github.com", "example.org"),
            body.replace(":123", ":0"), body.replace("uploaded", "pending"),
            body.replace(digest, "bad"), body.replace("digest", "missing"),
            body.replace(asset, "$asset,$asset"), body.replace("x64", "arm64")
        )) {
            assertTrue(runCatching { WindowsRelease.parse(invalid) }.isFailure)
        }
    }

    @Test fun fallbackNeverSilentlyDowngrades() {
        val page = WindowsRelease.PAGE.removeSuffix("latest") + "tag/"
        assertEquals(79743719L, WindowsRelease.confirmedFallback(page + "v0.70").size)
        for (location in listOf(null, page + "v0.71", page + "v0.69.2", "https://example.org/tag/v0.70")) {
            assertTrue(runCatching { WindowsRelease.confirmedFallback(location) }.isFailure)
        }
    }

    @Test fun liveDownloadWhenRequested() = runBlocking {
        if (System.getenv("SEESEA_VERIFY_WINDOWS") != "1") return@runBlocking
        val file = Files.createTempFile("windows-release", ".part").toFile()
        try {
            val release = WindowsRelease.fetch(file) { _, _ -> }
            assertEquals(release.size, file.length())
            println("Verified " + release.name + " " + release.sha256)
        } finally {
            file.delete()
        }
    }
}
