// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class RetiredDiagnosticsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlyLegacyArtifactsArePurged() {
        val root = folder.root
        val obsolete = listOf("local-crash-records/crash-record-0.txt",
            "diagnostics/stall/stall-20261213-123456.txt", "diagnostics/crash-20261213-123456-000-1.txt",
            "diagnostics/penguin-diagnostics-20261213-123456.zip")
        val retained = listOf("diagnostics/notes.txt", "local-crash-records/other.txt",
            "dictionary.zip", "crash-record-0.txt")
        (obsolete + retained).forEach { root.resolve(it).apply { parentFile.mkdirs(); writeText("sample") } }
        repeat(2) { RetiredDiagnostics.removeFiles(root, root, root) }
        obsolete.forEach { assertFalse(it, root.resolve(it).exists()) }
        retained.forEach { assertTrue(it, root.resolve(it).exists()) }
    }
}
