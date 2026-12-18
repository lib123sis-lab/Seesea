// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FcitxGatewayFakeTest {

    private class FakeGateway : FcitxGateway {
        val resets = mutableListOf<Long>()
        val selections = mutableListOf<Int>()
        var words = arrayOf("你好", "你号")

        override suspend fun reset() {
            resets += 1L
        }

        override suspend fun select(index: Int): Boolean {
            selections += index
            return index in words.indices
        }

        override suspend fun candidates(offset: Int, limit: Int): Array<String> =
            words.drop(offset).take(limit).toTypedArray()
    }

    @Test
    fun fakeDrivesTheCommitFlow() = runBlocking {
        val gateway = FakeGateway()
        assertEquals("你好", gateway.candidates(0, 1).first())
        assertTrue(gateway.select(1))
        gateway.reset()
        assertEquals(listOf(1), gateway.selections)
        assertEquals(1, gateway.resets.size)
    }
}