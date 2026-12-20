// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateChecksTest {
    @Test fun badgeRequiresOptInAndSameInstalledVersion() {
        assertEquals(true, UpdateChecks.showBadge(true, 1432, 1432))
        assertEquals(false, UpdateChecks.showBadge(false, 1432, 1432))
        assertEquals(false, UpdateChecks.showBadge(true, 1432, 1433))
        assertEquals(false, UpdateChecks.showBadge(true, -1, 1432))
    }

    @Test fun briefKeepsShortNotesAndLimitsLinesAndCharacters() {
        assertEquals("", UpdateChecks.brief("  "))
        assertEquals("A\nB", UpdateChecks.brief("A\nB"))
        assertEquals("A\nB\nC\nD…", UpdateChecks.brief("A\nB\nC\nD\nE"))
        assertEquals("a".repeat(239) + "…", UpdateChecks.brief("a".repeat(239) + "🌊"))
    }

    @Test fun periodsAndFallback() {
        assertEquals(listOf(1, 3, 7), UpdateChecks.periods)
        assertEquals(86400000L, UpdateChecks.interval(1))
        assertEquals(259200000L, UpdateChecks.interval(3))
        assertEquals(604800000L, UpdateChecks.interval(7))
        assertEquals(86400000L, UpdateChecks.interval(-1))
    }
}
