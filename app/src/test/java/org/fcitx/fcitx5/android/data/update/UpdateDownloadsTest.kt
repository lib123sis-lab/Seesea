// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDownloadsTest {
    @Test fun onlyCompletedUpdaterVersionsAreEligible() {
        val name = "Seesea-1662-" + "a".repeat(64) + "-" + "b".repeat(32) + ".delta"
        assertFalse(UpdateDownloads.installedPatch(name, 1652))
        assertTrue(UpdateDownloads.installedPatch(name, 1662))
        assertTrue(UpdateDownloads.installedPatch(name, 1672))
        for (other in listOf("../$name", "$name.zip", "fcitx5-auto-20261222-193011.zip",
            "Seesea-0.76-arm64-v8a.apk", "notes.delta", name.replace("1662", "9999999999"))) {
            assertFalse(UpdateDownloads.installedPatch(other, 1672))
        }
    }
}
