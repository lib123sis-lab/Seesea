// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

/**
 * Single input-thread writer. Readers in engine jobs compare only the dimensions
 * their operation depends on. Never reset counters on an editor change (ABA).
 */
internal class EditorRevisions {
    @Volatile var session = 0L
        private set
    @Volatile var movement = 0L
        private set
    @Volatile var key = 0L
        private set

    private var down = -1L
    private var released = -1L

    fun editorChanged() { session++; cancelGesture() }
    fun cursorChanged() { movement++; cancelGesture() }
    private fun cancelGesture() { down = -1L; released = -1L }

    // installDeleteDrag emits Down, DeleteSelection(0), then the real tap.
    // Keep all three epochs for undo, but only one of them edits the spelling.
    fun keyDispatched(backspaceDown: Boolean = false, stationaryUp: Boolean = false): Boolean {
        key++
        val tapRelease = stationaryUp && down == key - 1
        down = if (backspaceDown) key else -1L
        if (tapRelease) released = key
        return tapRelease
    }

    fun tapImmediatelyAfter(previous: Long) =
        key == previous + 1 || (key == previous + 3 && released == key - 1)
}
