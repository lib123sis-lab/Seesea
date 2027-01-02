// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.junit.Assert.assertEquals
import org.junit.Test

class RestoreChoicesTest {
    @Test fun everySubsetRestoresOnlyPresentItems() {
        val actions = RestoreAction.entries
        for (mask in 0 until (1 shl actions.size)) {
            val present = actions.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
            val groups = restoreChoices(present)
            assertEquals(present.map { it.group }.distinct().sorted(), groups)
            assertEquals(present, selectedActions(present, groups, BooleanArray(groups.size) { true }))
        }
    }

    @Test fun deselectingOneGroupLeavesOthersIntact() {
        val all = RestoreAction.entries.toSet()
        val groups = restoreChoices(all)
        assertEquals(6, groups.size)
        val ticks = BooleanArray(groups.size)
        assertEquals(emptySet<RestoreAction>(), selectedActions(all, groups, ticks))
        for (index in groups.indices) {
            ticks.fill(true)
            ticks[index] = false
            assertEquals(all.filterNot { it.group == groups[index] }.toSet(), selectedActions(all, groups, ticks))
        }
    }

    @Test fun settingsDoNotImportPinnedContentOrTypingHistory() {
        val all = RestoreAction.entries.toSet()
        assertEquals(setOf(RestoreAction.APPLICATION, RestoreAction.CLIPBOARD),
            selectedActions(all, restoreChoices(all), booleanArrayOf(false, false, true, false, false, false)))
    }
}
