/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.clipboard

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Serializes clipboard delete history; the store owns atomic row validation and persistence. */
internal class ClipboardDeleteJournal<T>(private val store: Store<T>) {
    interface Store<T> {
        suspend fun delete(ids: List<Int>): List<T>
        suspend fun deleteAll(skipPinned: Boolean): List<T>
        suspend fun restore(items: List<T>): Boolean
        suspend fun redo(items: List<T>): Boolean
    }
    enum class Result { APPLIED, EMPTY, STALE, FAILED }
    private val mutex = Mutex()
    private val deleted = ArrayDeque<List<T>>()
    private val restored = ArrayDeque<List<T>>()
    private var blockedUndo = false
    private var blockedRedo = false
    val canUndo get() = deleted.isNotEmpty() && !blockedUndo
    val canRedo get() = restored.isNotEmpty() && !blockedRedo
    val latestDeletionSize get() = deleted.lastOrNull()?.size ?: 0

    suspend fun delete(ids: List<Int>): Result = mutex.withLock {
        withContext(NonCancellable) { runCatching { record(store.delete(ids.distinct())) }.getOrDefault(Result.FAILED) }
    }
    suspend fun deleteAll(skipPinned: Boolean): Result = mutex.withLock {
        withContext(NonCancellable) { runCatching { record(store.deleteAll(skipPinned)) }.getOrDefault(Result.FAILED) }
    }
    private fun record(items: List<T>): Result {
        if (items.isEmpty()) return Result.EMPTY
        deleted.addLast(items.toList())
        if (deleted.size > 20) deleted.removeFirst()
        restored.clear()
        blockedUndo = false
        blockedRedo = false
        return Result.APPLIED
    }
    suspend fun undo(): Result = mutex.withLock {
        withContext(NonCancellable) {
            if (blockedUndo) return@withContext Result.EMPTY
            val items = deleted.lastOrNull() ?: return@withContext Result.EMPTY
            try {
                if (!store.restore(items)) { blockedUndo = true; return@withContext Result.STALE }
                deleted.removeLast()
                restored.addLast(items)
                blockedUndo = false
                blockedRedo = false
                Result.APPLIED
            } catch (e: Exception) { Result.FAILED }
        }
    }
    suspend fun redo(): Result = mutex.withLock {
        withContext(NonCancellable) {
            if (blockedRedo) return@withContext Result.EMPTY
            val items = restored.lastOrNull() ?: return@withContext Result.EMPTY
            try {
                if (!store.redo(items)) { blockedRedo = true; return@withContext Result.STALE }
                restored.removeLast()
                deleted.addLast(items)
                blockedUndo = false
                blockedRedo = false
                Result.APPLIED
            } catch (e: Exception) { Result.FAILED }
        }
    }
}
