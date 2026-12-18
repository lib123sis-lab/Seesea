/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `@` 后缀候选的触发状态机：用户报「按 @ 完全不出后缀」，根因是状态从来没被置位。
 */
class EmailChipStateTest {

    @Test
    fun `at arms the strip`() {
        val state = EmailChipState()
        assertFalse(state.armed)
        assertTrue(state.noteCommitted("@"))
        assertTrue(state.armed)
    }

    @Test
    fun `local part plus at arms the strip`() {
        val state = EmailChipState()
        assertTrue(state.noteCommitted("a@"))
        assertTrue(state.armed)
    }

    @Test
    fun `typing a letter after at disarms`() {
        val state = EmailChipState()
        state.noteCommitted("@")
        assertTrue(state.noteCommitted("q"))
        assertFalse(state.armed)
    }

    @Test
    fun `repeated at does not report a change`() {
        val state = EmailChipState()
        assertTrue(state.noteCommitted("@"))
        assertFalse(state.noteCommitted("@"))
        assertTrue(state.armed)
    }

    @Test
    fun `empty commit is ignored`() {
        val state = EmailChipState()
        assertFalse(state.noteCommitted(""))
        assertFalse(state.armed)
    }

    @Test
    fun `committing a domain chip disarms`() {
        val state = EmailChipState()
        state.noteCommitted("@")
        assertTrue(state.noteCommitted("qq.com"))
        assertFalse(state.armed)
    }

    @Test
    fun `clear only reports a change when armed`() {
        val state = EmailChipState()
        assertFalse(state.clear())
        state.noteCommitted("@")
        assertTrue(state.clear())
        assertFalse(state.armed)
        assertEquals(false, state.armed)
    }
}
