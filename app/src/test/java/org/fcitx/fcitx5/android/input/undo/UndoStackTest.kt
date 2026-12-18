/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.undo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoStackTest {

    @Test
    fun pushUndoRedoRoundTrip() {
        val stack = UndoStack<String>(capacity = 20)
        assertFalse(stack.canUndo)
        assertFalse(stack.canRedo)
        assertTrue(stack.push("a", "b"))
        assertTrue(stack.canUndo)
        assertEquals("a", stack.undo("b"))
        assertTrue(stack.canRedo)
        assertEquals("b", stack.redo("a"))
        assertFalse(stack.canRedo)
    }

    @Test
    fun capacityDropsOldestPair() {
        val stack = UndoStack<Int>(capacity = 2)
        assertTrue(stack.push(0, 1))
        assertTrue(stack.push(1, 2))
        assertTrue(stack.push(2, 3))
        assertEquals(2, stack.undoCount)
        assertEquals(2, stack.undo(3))
        assertEquals(1, stack.undo(2))
        assertNull(stack.undo(1))
        assertFalse(stack.canUndo)
    }

    @Test
    fun clearEmptiesBothDirections() {
        val stack = UndoStack<String>(capacity = 4)
        stack.push("a", "b")
        stack.undo("b")
        assertTrue(stack.canRedo)
        stack.clear()
        assertFalse(stack.canUndo)
        assertFalse(stack.canRedo)
        assertNull(stack.undo("a"))
        assertNull(stack.redo("b"))
    }

    @Test
    fun emptyStackReturnsNull() {
        val stack = UndoStack<String>()
        assertNull(stack.undo("x"))
        assertNull(stack.redo("x"))
    }

    @Test
    fun undoThenRedoKeepsOrder() {
        val stack = UndoStack<Int>(capacity = 8)
        stack.push(0, 1)
        stack.push(1, 2)
        stack.push(2, 3)
        assertEquals(2, stack.undo(3))
        assertEquals(1, stack.undo(2))
        assertEquals(2, stack.redo(1))
        assertEquals(3, stack.redo(2))
        assertNull(stack.redo(3))
    }

    @Test
    fun newPushClearsRedoAndNoOpPushIsIgnored() {
        val stack = UndoStack<String>(capacity = 4)
        assertFalse(stack.push("same", "same"))
        assertFalse(stack.canUndo)
        stack.push("a", "b")
        assertEquals("a", stack.undo("b"))
        // 撤销后再做新操作，原有重做分支失效。
        stack.push("a", "c")
        assertFalse(stack.canRedo)
        // 状态漂移时拒绝回滚，避免把过期快照盖回去。
        assertNull(stack.undo("b"))
        // 撤销分支已经被新操作丢弃，不能再重做。
        assertNull(stack.redo("a"))
    }
}
