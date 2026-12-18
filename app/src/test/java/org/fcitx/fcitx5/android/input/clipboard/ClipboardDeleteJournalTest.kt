package org.fcitx.fcitx5.android.input.clipboard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ClipboardDeleteJournalTest {
    data class Row(val id: Int, val text: String, val pinned: Boolean = false)
    private class FakeStore(initial: List<Row>) : ClipboardDeleteJournal.Store<Row> {
        val visible = initial.associateBy { it.id }.toMutableMap()
        val deleted = mutableMapOf<Int, Row>()
        var failRestore = false
        var restoreStarted: CompletableDeferred<Unit>? = null
        var restoreRelease: CompletableDeferred<Unit>? = null
        override suspend fun delete(ids: List<Int>): List<Row> = ids.distinct().mapNotNull { visible.remove(it)?.also { row -> deleted[row.id] = row } }
        override suspend fun deleteAll(skipPinned: Boolean): List<Row> = delete(visible.values.filter { !skipPinned || !it.pinned }.map { it.id })
        override suspend fun restore(items: List<Row>): Boolean {
            restoreStarted?.complete(Unit)
            restoreRelease?.await()
            if (failRestore) throw IllegalStateException("synthetic write failure")
            if (items.any { deleted[it.id] != it }) return false
            items.forEach { deleted.remove(it.id); visible[it.id] = it }
            return true
        }
        override suspend fun redo(items: List<Row>): Boolean {
            if (items.any { visible[it.id] != it }) return false
            items.forEach { visible.remove(it.id); deleted[it.id] = it }
            return true
        }
    }
    @Test fun failedUndoRetainsUndoAndCanBeRetried() = runBlocking {
        val row = Row(1, "synthetic")
        val store = FakeStore(listOf(row))
        val journal = ClipboardDeleteJournal(store)
        assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.delete(listOf(1)))
        store.failRestore = true
        assertEquals(ClipboardDeleteJournal.Result.FAILED, journal.undo())
        assertTrue(journal.canUndo)
        assertFalse(journal.canRedo)
        store.failRestore = false
        assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.undo())
        assertEquals(row, store.visible[1])
    }
    @Test fun changedRecordRejectsWholeRedoAndDisablesStaleRedo() = runBlocking {
        val store = FakeStore(listOf(Row(1, "one"), Row(2, "two")))
        val journal = ClipboardDeleteJournal(store)
        journal.delete(listOf(1, 2)); journal.undo()
        store.visible[1] = Row(1, "edited", true)
        assertEquals(ClipboardDeleteJournal.Result.STALE, journal.redo())
        assertEquals(setOf(1, 2), store.visible.keys)
        assertFalse(journal.canRedo)
        assertFalse(journal.canUndo)
    }
    @Test fun multipleBatchesRoundTripAndNewDeletionClearsRedo() = runBlocking {
        val store = FakeStore(listOf(Row(1, "a"), Row(2, "b"), Row(3, "c", true)))
        val journal = ClipboardDeleteJournal(store)
        journal.delete(listOf(1)); journal.deleteAll(true)
        assertEquals(setOf(3), store.visible.keys)
        journal.undo(); journal.undo()
        assertEquals(setOf(1, 2, 3), store.visible.keys)
        journal.redo(); journal.redo()
        assertEquals(setOf(3), store.visible.keys)
        journal.undo()
        journal.delete(listOf(3))
        assertFalse(journal.canRedo)
        assertEquals(setOf(2), store.visible.keys)
    }

    @Test fun latestDeletionSizeMatchesOneUndoEvenAfterTheOldestBatchesExpire() = runBlocking {
        val store = FakeStore((1..23).map { Row(it, "synthetic $it") })
        val journal = ClipboardDeleteJournal(store)
        for (id in 1..21) assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.delete(listOf(id)))
        assertEquals(1, journal.latestDeletionSize)
        assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.delete(listOf(22, 23, 23)))
        assertEquals(2, journal.latestDeletionSize)
        assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.undo())
        assertEquals(setOf(22, 23), store.visible.keys)
        assertEquals(1, journal.latestDeletionSize)
        assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.redo())
        assertEquals(2, journal.latestDeletionSize)
        repeat(20) { assertEquals(ClipboardDeleteJournal.Result.APPLIED, journal.undo()) }
        assertFalse(journal.canUndo)
        assertEquals(0, journal.latestDeletionSize)
        assertEquals(setOf(1, 2), store.deleted.keys)
    }
    @Test fun cancelledCallerDoesNotLoseCommittedUndoState() = runBlocking {
        val store = FakeStore(listOf(Row(1, "a")))
        val journal = ClipboardDeleteJournal(store)
        journal.delete(listOf(1))
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        store.restoreStarted = started
        store.restoreRelease = release
        val task = launch { journal.undo() }
        started.await()
        task.cancel()
        release.complete(Unit)
        task.join()
        assertEquals("a", store.visible[1]?.text)
        assertFalse(journal.canUndo)
        assertTrue(journal.canRedo)
    }}
