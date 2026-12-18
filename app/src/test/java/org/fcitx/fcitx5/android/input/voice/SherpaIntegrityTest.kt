/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SherpaIntegrityTest {
    private val correct = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    @Test fun existingModelMustMatchDigestEvenWhenLengthMatches() {
        val f = Files.createTempFile("existing-model", ".test").toFile()
        try { f.writeText("xyz"); assertFalse(SherpaIntegrity.valid(f, 3, correct)); f.writeText("abc"); assertTrue(SherpaIntegrity.valid(f, 3, correct)) } finally { f.delete() }
    }
    @Test fun mismatchedDigestRetriesNextSource() = runBlocking {
        val parent = Files.createTempDirectory("model-test").toFile()
        try {
            SherpaIntegrity.staging(parent) { dir ->
                val f = File(dir,"model")
                SherpaIntegrity.fetchVerified(listOf("bad", "good"), f, 3, correct) { url, out -> out.writeText(if (url == "bad") "xyz" else "abc") }
                assertEquals("abc", f.readText())
            }
            assertEquals(0, parent.listFiles()!!.size)
        } finally { parent.delete() }
    }
    @Test fun failedFetchRemovesStagingAndLeavesExistingFileAlone() = runBlocking {
        val parent = Files.createTempDirectory("model-test").toFile()
        val existing = File(parent,"existing").apply { writeText("old") }
        try {
            try {
                SherpaIntegrity.staging(parent) { dir ->
                    SherpaIntegrity.fetchVerified(listOf("bad"), File(dir,"model"), 3, correct) { _, out -> out.writeText("xyz") }
                }
                fail("invalid digest accepted")
            } catch (_: java.io.IOException) { }
            assertEquals("old", existing.readText())
            assertEquals(listOf("existing"), parent.listFiles()!!.map { it.name })
        } finally { existing.delete(); parent.delete() }
    }
    @Test fun cancellationRemovesStagingAndDoesNotRetry() = runBlocking {
        val parent = Files.createTempDirectory("model-test").toFile()
        var calls = 0
        try {
            try {
                SherpaIntegrity.staging(parent) { dir ->
                    SherpaIntegrity.fetchVerified(listOf("first", "second"), File(dir,"model"), 3, correct) { _, out ->
                        calls++; out.writeText("abc"); throw kotlinx.coroutines.CancellationException("cancel")
                    }
                }
                fail("cancellation swallowed")
            } catch (_: kotlinx.coroutines.CancellationException) { }
            assertEquals(1, calls)
            assertEquals(0, parent.listFiles()!!.size)
        } finally { parent.delete() }
    }
}
