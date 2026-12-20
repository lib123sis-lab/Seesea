// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DictionarySegmentsInstrumentedTest {
    @Test fun overOneMillionRealRows() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("largeImport") == "yes")
        val root = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val dir = File(root, java.util.UUID.randomUUID().toString())
        check(dir.mkdirs())
        try {
            val source = File(dir, "large.tsv")
            source.bufferedWriter().use { out ->
                val comment = "#" + "x".repeat(4094) + "\n"
                repeat(32769) { out.write(comment) }
                repeat(1_000_001) { out.write("词$it\tci\n") }
                out.write("湖一师\thuyishi\n")
            }
            assertTrue(source.length() > 128L * 1024 * 1024)
            val files = ArrayList<File>()
            val result = DictionarySegments.write(dir, "large", 1234, {}, { emit ->
                org.fcitx.fcitx5.android.ui.main.settings.PersonalDictionaryImport.read(source, emit)
            }) { files.add(it) }
            assertEquals(1_000_002, result.accepted)
            assertEquals("湖一师", DictionaryPack.open(files.last(), true).find("huyishi", false).single().word)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun importKeepsOrderAndDeduplicatesAcrossSegments() {
        val root = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val dir = File(root, java.util.UUID.randomUUID().toString())
        check(dir.mkdirs())
        try {
            val files = ArrayList<File>()
            val result = DictionarySegments.write(dir, "fixture", 1234, {}, { emit ->
                repeat(32) { emit(UserDictEntry("词$it", "ci")) }
                emit(UserDictEntry("词0", "ci"))
                emit(UserDictEntry("湖一师", "huyishi"))
            }, 8) { files.add(it) }
            assertEquals(DictionaryPack.Summary(33, 1), result)
            assertEquals(5, files.size)
            val parts = files.map { DictionaryPack.open(it, true) }
            assertEquals(List(32) { "词$it" }, parts.flatMap { it.find("ci", false) }.map { it.word })
            assertEquals("湖一师", parts.last().find("huyishi", false).single().word)
            assertEquals(files.toSet(), dir.listFiles()!!.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }
}
