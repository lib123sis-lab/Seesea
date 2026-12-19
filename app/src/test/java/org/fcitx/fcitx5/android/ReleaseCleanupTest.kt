// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReleaseCleanupTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun cleanupOnlyTouchesKnownEvaluationArtifacts() {
        val dir = temp.newFolder("handwriting-eval")
        val names = listOf("23383-1.json", "samples-20261219.json", "report-20261219-150000.csv")
        names.forEach { dir.resolve(it).writeText("test") }
        dir.resolve("personal.json").writeText("keep")
        val outside = temp.newFile(names.first())
        repeat(2) { ReleaseCleanup.removeEvaluationFiles(temp.root) }
        assertTrue(outside.isFile)
        assertEquals(listOf("personal.json"), dir.list()!!.toList())
    }
}
