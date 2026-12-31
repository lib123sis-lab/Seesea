// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceValues
import org.fcitx.fcitx5.android.data.backup.BackupTypingControls
import org.junit.Assert.*
import org.junit.Test

class ClipboardRetentionTest {
    private val offered = intArrayOf(1, 3, 12, 24, 72, 168, 720)

    @Test fun sliderUsesOnlyCurrentHourAndDayBudgets() {
        assertArrayEquals(offered, ClipboardRetention.options)
        assertEquals(1, ClipboardRetention.DEFAULT_HOURS)
        assertEquals(2_592_000_000L, ClipboardRetention.windowMillis(offered.last()))
    }

    @Test fun oldHoursRoundUpToTheNearestAvailableBudget() {
        for (old in 1..720) {
            assertEquals(offered.first { it >= old }, ClipboardRetention.normalize(old))
        }
        assertEquals(1, ClipboardRetention.normalize(Int.MIN_VALUE))
        assertEquals(720, ClipboardRetention.normalize(Int.MAX_VALUE))
    }

    @Test fun dayBasedPreferencesKeepTheirDurationWithinTheCurrentBounds() {
        for ((days, hours) in mapOf(-1 to 1, 0 to 1, 1 to 24, 2 to 72, 3 to 72, 7 to 168,
                30 to 720, 90 to 720, 365 to 720, Int.MAX_VALUE to 720)) {
            assertEquals(hours, ClipboardRetention.fromDays(days))
        }
    }

    @Test fun portableHoursAcceptAllChoicesAndPreviouslyPublishedValuesOnly() {
        val store = BackupTypingControls.STORE
        val key = "clipboard_hours"
        val rules = mapOf(store to BackupTypingControls.clipboardRules)
        for (value in offered + intArrayOf(2, 6, 18)) {
            val data = mapOf(store to mapOf(key to value))
            val bytes = BackupPreferenceValues.encode(data, rules.mapValues { it.value.keys })
            val decoded = BackupPreferenceRules.decode(bytes, rules)
            assertEquals(data, decoded)
            assertEquals(offered.first { it >= value }, BackupTypingControls.restoredHours(decoded.getValue(store)))
        }
        assertNull(BackupTypingControls.restoredHours(emptyMap()))
        val rule = BackupTypingControls.clipboardRules.getValue(key)
        for (bad in listOf(-1, 0, 4, 7, 30, 71, 169, 721, Int.MAX_VALUE, 72L, "168", false)) {
            assertFalse("Should reject $bad", rule.accepts(bad))
            assertNull(BackupTypingControls.restoredHours(mapOf(key to bad)))
        }
    }
}
