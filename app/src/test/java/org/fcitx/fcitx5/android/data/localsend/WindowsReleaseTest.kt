// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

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
                    WindowsRelease.verifiedCopy(payload.byteInputStream(), file, 3L, digest) {}
                    fail(payload)
                } catch (_: IOException) {
                    assertFalse(file.exists())
                }
            }
            WindowsRelease.verifiedCopy("abc".byteInputStream(), file, 3L, digest) {}
            assertEquals("abc", file.readText())
        } finally {
            file.delete()
        }
    }

    @Test fun cancellationRemovesPartialFile() = runBlocking {
        val file = Files.createTempFile("release", ".part").toFile()
        try {
            WindowsRelease.verifiedCopy("abc".byteInputStream(), file, 3L, digest) { throw CancellationException() }
            fail()
        } catch (_: CancellationException) {
            assertFalse(file.exists())
        } finally {
            file.delete()
        }
    }
}
