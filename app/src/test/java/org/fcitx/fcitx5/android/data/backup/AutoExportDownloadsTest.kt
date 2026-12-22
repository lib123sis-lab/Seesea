// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.junit.Assert.*
import org.junit.Test

class AutoExportDownloadsTest {
    @Test fun onlyManagedArchiveNamesAreEligible() {
        val pattern = AutoExportDownloads.automatic
        assertEquals("Download/Seesea", AutoExportDownloads.PATH)
        assertTrue(pattern.matches("fcitx5-auto-20261221-102930.zip"))
        for (name in listOf("user.zip", "fcitx5-user-data.zip", "fcitx5-auto-personal.zip",
            "fcitx5-auto-20261221-102930.zip.tmp", "fcitx5-auto-20261221-102930 (1).zip")) {
            assertFalse(name, pattern.matches(name))
        }
    }
}
