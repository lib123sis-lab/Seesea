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

    fun editorChanged() { session++ }
    fun cursorChanged() { movement++ }
    fun keyDispatched() { key++ }
}
