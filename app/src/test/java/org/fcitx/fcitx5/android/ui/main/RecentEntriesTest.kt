// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import org.junit.Assert.assertEquals
import org.junit.Test

/** P4: ordering and de-duplication of the home page's four recent shortcuts. */
class RecentEntriesTest {

    @Test
    fun newestEntryMovesToTheFront() {
        assertEquals(
            listOf("voice", "clipboard", "guide"),
            RecentEntries.insert(listOf("clipboard", "guide"), "voice")
        )
    }

    @Test
    fun repeatMovesInsteadOfDuplicating() {
        assertEquals(
            listOf("guide", "clipboard", "voice"),
            RecentEntries.insert(listOf("clipboard", "voice", "guide"), "guide")
        )
    }

    @Test
    fun orderIsCappedAtFour() {
        assertEquals(
            listOf("new", "a", "b", "c"),
            RecentEntries.insert(listOf("a", "b", "c", "d"), "new")
        )
    }

    @Test
    fun blankIdNeverEntersTheList() {
        assertEquals(
            listOf("a", "b"),
            RecentEntries.insert(listOf("a", "b"), "   ")
        )
    }

    @Test
    fun corruptedDuplicatesAreCollapsed() {
        assertEquals(
            listOf("x", "a"),
            RecentEntries.insert(listOf("x", "x", "a", "a"), "x")
        )
    }

    @Test
    fun nonPositiveLimitYieldsEmptyList() {
        assertEquals(emptyList<String>(), RecentEntries.insert(listOf("a"), "b", limit = 0))
    }
}
