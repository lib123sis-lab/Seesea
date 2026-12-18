/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class DownloadSourcesTest {

    @Test
    fun nextSourceIsUsedOnlyAfterThePreviousOneIsExhausted() = runBlocking {
        val calls = mutableListOf<String>()
        DownloadSources.attempt(listOf("a", "b"), attemptsPerUrl = 2) { url ->
            calls += url
            if (url == "a") throw IOException("mirror down")
            "ok"
        }
        assertEquals(listOf("a", "a", "b"), calls)
    }

    @Test
    fun successStopsAtTheFirstWorkingSource() = runBlocking {
        val calls = mutableListOf<String>()
        val result = DownloadSources.attempt(listOf("a", "b", "c"), attemptsPerUrl = 2) { url ->
            calls += url
            "from-$url"
        }
        assertEquals("from-a", result)
        assertEquals(listOf("a"), calls)
    }

    @Test
    fun allSourcesFailingReportsTheLastError() {
        val mirror = IOException("mirror down")
        val modelScope = IOException("modelscope down")
        val official = IOException("official down")
        val errors = mapOf("a" to mirror, "b" to modelScope, "c" to official)
        val failures = mutableListOf<String>()

        val thrown = assertThrows(IOException::class.java) {
            runBlocking {
                DownloadSources.attempt(listOf("a", "b", "c"), attemptsPerUrl = 1) { url ->
                    failures += url
                    throw errors.getValue(url)
                }
            }
        }

        assertEquals(listOf("a", "b", "c"), failures)
        assertSame(official, thrown.cause)
        assertTrue(thrown.message!!.contains("所有下载源"))
    }

    @Test
    fun cancellationOfAWorkerIsNotSwallowed() {
        val thrown = assertThrows(CancellationException::class.java) {
            runBlocking {
                DownloadSources.attempt(listOf("a", "b"), attemptsPerUrl = 2) {
                    throw CancellationException("cancelled by the user")
                }
            }
        }
        assertEquals("cancelled by the user", thrown.message)
    }
}
