package org.fcitx.fcitx5.android.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U5：长按退格撤回「上一次上字」的触发条件（[canUndoLastCommit]）。
 */
class UndoLastCommitTest {

    @Test
    fun `undo is allowed right after the last commit`() {
        assertTrue(
            UndoCommitGate.canUndoLastCommit(
                nowMs = 1_000L,
                lastCommitAtMs = 1_000L,
                preeditEmpty = true,
                committedLength = 3
            )
        )
    }

    @Test
    fun `non empty preedit blocks the undo`() {
        assertFalse(
            UndoCommitGate.canUndoLastCommit(
                nowMs = 1_000L,
                lastCommitAtMs = 1_000L,
                preeditEmpty = false,
                committedLength = 3
            )
        )
    }

    @Test
    fun `window boundary is inclusive at thirty seconds`() {
        assertTrue(
            UndoCommitGate.canUndoLastCommit(
                nowMs = 31_000L,
                lastCommitAtMs = 1_000L,
                preeditEmpty = true,
                committedLength = 3
            )
        )
        assertFalse(
            UndoCommitGate.canUndoLastCommit(
                nowMs = 31_001L,
                lastCommitAtMs = 1_000L,
                preeditEmpty = true,
                committedLength = 3
            )
        )
    }

    @Test
    fun `nothing committed means nothing to undo`() {
        assertFalse(
            UndoCommitGate.canUndoLastCommit(
                nowMs = 1_000L,
                lastCommitAtMs = 0L,
                preeditEmpty = true,
                committedLength = 0
            )
        )
        assertFalse(
            UndoCommitGate.canUndoLastCommit(
                nowMs = 1_000L,
                lastCommitAtMs = 500L,
                preeditEmpty = true,
                committedLength = 0
            )
        )
    }
}
