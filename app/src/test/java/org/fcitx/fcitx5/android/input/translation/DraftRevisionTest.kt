// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.junit.Assert.*
import org.junit.Test

class DraftRevisionTest {
    @Test fun changesFollowActualContentAndDirection() {
        val revision = DraftRevision()
        val editable = StringBuilder("我")
        assertTrue(revision.changed(editable, 0, 1, 0))
        assertFalse(revision.changed(editable, 0, 1, 100))
        editable.append("们")
        assertTrue(revision.changed(editable, 0, 1, 130))
        assertEquals(540L, revision.pause(false))
        assertTrue(revision.changed(editable, -1, 1, 140))
        assertTrue(revision.changed(editable, -1, 2, 150))
        assertFalse(revision.changed("我们", -1, 2, 160))
        assertTrue(revision.changed("", -1, 2, 180))
    }

    @Test fun sentenceBoundaryAndPowerSaving() {
        val revision = DraftRevision()
        revision.changed("下午见", 0, 1, 0)
        assertEquals(420L, revision.pause(false))
        revision.changed("下午见。", 0, 1, 100)
        assertEquals(120L, revision.pause(false))
        assertEquals(950L, revision.pause(true))
        revision.changed("测试".repeat(100), 0, 1, 200)
        assertEquals(650L, revision.pause(false))
    }
}
