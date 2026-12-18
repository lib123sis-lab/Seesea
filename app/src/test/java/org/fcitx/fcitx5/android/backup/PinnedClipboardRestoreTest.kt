// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.backup.*
import org.junit.Assert.*
import org.junit.Test

class PinnedClipboardRestoreTest {
    private fun item(text: String, sensitive: Boolean = false, type: String = "text/plain") =
        BackupPinnedClipboard.Item(text, true, false, 123, type, sensitive)
    private class Store : PinnedClipboardRestore.Store {
        val rows = mutableListOf<BackupPinnedClipboard.Item>()
        var transactions = 0
        var failAt = Int.MAX_VALUE
        private var writes = 0
        override suspend fun <T> transaction(block: suspend () -> T): T {
            transactions++
            val old = rows.toList()
            try { return block() } catch (e: Exception) { rows.clear(); rows.addAll(old); throw e }
        }
        override suspend fun find(item: BackupPinnedClipboard.Item): PinnedClipboardRestore.Existing? =
            rows.indexOfFirst { !it.deleted && it.text == item.text && it.type == item.type && it.sensitive == item.sensitive }
                .takeIf { it >= 0 }?.let { PinnedClipboardRestore.Existing(it, rows[it].pinned) }
        private fun write() { if (++writes == failAt) throw IllegalStateException("synthetic write failure") }
        override suspend fun pin(id: Int) { write(); rows[id] = rows[id].copy(pinned = true) }
        override suspend fun insert(item: BackupPinnedClipboard.Item) { write(); rows.add(item) }
    }
    @Test fun mergesWithoutOverwritingOrDeletingExistingHistoryAndIsIdempotent() = runBlocking {
        val store = Store()
        store.rows.add(item("已有历史").copy(pinned = false, timestamp = 9))
        store.rows.add(item("保留原钉住"))
        val payload = BackupPinnedClipboard.encode(listOf(item("已有历史"), item("新钉住", true), item("新钉住", true)))
        val result = PinnedClipboardRestore.restore(payload, store)
        assertEquals(PinnedClipboardRestore.Result(1, 1, 1), result)
        assertEquals(3, store.rows.size)
        assertTrue(store.rows.first().pinned)
        assertEquals(9L, store.rows.first().timestamp)
        assertTrue(store.rows.any { it.text == "保留原钉住" })
        assertEquals(PinnedClipboardRestore.Result(0, 0, 3), PinnedClipboardRestore.restore(payload, store))
        assertEquals(3, store.rows.size)
    }
    @Test fun databaseFailureRollsBackEveryPinAndInsert() = runBlocking {
        val store = Store()
        val original = item("历史").copy(pinned = false)
        store.rows.add(original); store.failAt = 2
        try {
            PinnedClipboardRestore.restore(BackupPinnedClipboard.encode(listOf(item("历史"), item("新增"))), store)
            fail("must fail")
        } catch (_: IllegalStateException) { }
        assertEquals(listOf(original), store.rows)
    }
    @Test fun malformedPayloadNeverStartsDatabaseTransaction() = runBlocking {
        val store = Store()
        try { PinnedClipboardRestore.restore("{}".toByteArray(), store); fail("must reject") }
        catch (_: IllegalArgumentException) { }
        assertEquals(0, store.transactions)
    }
    @Test fun typeAndSensitivityRemainDistinctAndDeletedRowsAreNeverResurrected() = runBlocking {
        val store = Store()
        store.rows.add(item("same").copy(deleted = true))
        val bytes = BackupPinnedClipboard.encode(listOf(item("same"), item("same", true), item("same", type="text/html")))
        assertEquals(PinnedClipboardRestore.Result(3, 0, 0), PinnedClipboardRestore.restore(bytes, store))
        assertTrue(store.rows.first().deleted)
        assertEquals(4, store.rows.size)
    }
}
