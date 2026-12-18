// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import org.junit.Assert.assertEquals
import org.junit.Test

class EditorRevisionsTest {
    @Test fun searchClearRequiresSameFieldAndFreshEmptyRestart() {
        val field = SearchField(10, Any(), "search", 3, 1)
        fun accept(next: SearchField? = field, time: Long = 75, restart: Boolean = true, end: Int = 0) =
            field.accepts(next, restart, 0, end, time)
        check(accept())
        check(!accept(field.copy(id = 4)) && !accept(field.copy(token = Any())))
        check(!accept(null) && !accept(time = -1) && !accept(restart = false) && !accept(end = 1))
    }

    @Test fun onlyOneObservedCollapseCanAwaitEmptyRestart() {
        val field = SearchField(10, Any(), "search", 3, 1)
        check(field.isSearchCollapse(true, 3, 4))
        check(!field.isSearchCollapse(false, 3, 4))
        check(!field.isSearchCollapse(true, 3, 5))
        check(!field.isSearchCollapse(true, 3, 3))
    }

    @Test fun changingEditorNeverRecyclesAKeyOrCursorVersion() {
        val versions = EditorRevisions()
        versions.keyDispatched()
        versions.keyDispatched()
        versions.cursorChanged()
        assertEquals(0L, versions.session)
        versions.editorChanged()
        assertEquals(1L, versions.session)
        assertEquals(1L, versions.movement)
        assertEquals(2L, versions.key)
    }
}
