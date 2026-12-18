/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Parses the shipped nine-key assets as plain files. This guards the generated tables
 * (`tools/gen_t9_index.py`) without needing an Android device: a bad key order or a dropped
 * acceptance word fails here before the APK is built.
 */
class NineKeyAssetsTest {

    private fun asset(path: String): File {
        val candidates = listOf(
            File("src/main/assets/$path"),
            File("app/src/main/assets/$path")
        )
        return candidates.firstOrNull { it.exists() } ?: error("asset not found: $path")
    }

    @Test
    fun indexTableContainsAcceptanceWords() {
        val lines = asset("usr/share/fcitx5/pinyin/t9-index.txt").useLines { it.toList() }
        assertEquals(2, NineKeyCandidateRules.indexVersion(lines.asSequence()))
        val index = NineKeyCandidateRules.parseIndex(lines.asSequence())
        assertTrue("index should keep all abbreviation buckets", index.size > 50_000)
        assertEquals("沮丧", index.getValue("57").first())
        assertTrue(index.getValue("2295").take(3).contains("蚌埠住了"))
        assertTrue(index.getValue("2295").take(3).contains("绷不住了"))
        assertEquals("可不可以", index.getValue("5259").first())
        assertEquals("寿喜锅", index.getValue("794").first())
        assertEquals("量大管饱", index.getValue("5342").first())
    }

    @Test
    fun fullTableSupportsExactAndPrefixRuns() {
        val full = asset("usr/share/fcitx5/pinyin/t9-full.txt").useLines { NineKeyFull.parse(it) }
        val words = mutableListOf<String>()
        val pinyins = mutableListOf<String>()
        full.appendExact("53285394", words, pinyins)
        val index = words.indexOf("可不可以")
        assertTrue("exact full-pinyin run should contain 可不可以", index >= 0)
        val pinyin = pinyins.getOrNull(index)
        assertNotNull(pinyin)
        assertEquals("ke bu ke y", full.partialHint("5328539", pinyin!!))

        val prefix = mutableListOf<String>()
        full.appendPrefix("5328539", prefix)
        assertTrue("kebukey prefix should contain 可不可以", prefix.contains("可不可以"))
    }
}
