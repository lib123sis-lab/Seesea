/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `hebei` used to return only the long words of the index bucket, never 河北, because the exact
 * full-pinyin run is skipped by `NineKeyFull.appendPrefix` (`key.length > digits.length`) and
 * [NineKeyLocalQuerySource] never asked for it. These tests pin both halves of that contract.
 */
class NineKeyQueryOrderTest {

    private fun fullAsset(): File {
        val candidates = listOf(
            File("src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt"),
            File("app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("missing t9-full.txt")
    }

    private fun loadFull(): NineKeyFull = fullAsset().bufferedReader().useLines { NineKeyFull.parse(it) }

    @Test
    fun exactRunCarriesTheShortWordThatPrefixWalkSkips() {
        val full = loadFull()
        val exact = ArrayList<String>()
        full.appendExact("43234", exact, null, 32)
        assertEquals("河北", exact.firstOrNull())

        // The prefix walk now includes the exact key as well, so both paths agree.
        val prefix = ArrayList<String>()
        full.appendPrefix("43234", prefix, null, 256)
        assertTrue(prefix.contains("河北"))
    }

    @Test
    fun queryPutsTheExactRunBeforeTheIndexBucket() {
        val full = loadFull()
        val snapshot = NineKeyLexicon.Snapshot(
            NineKeyTable.EMPTY, NineKeyTable.EMPTY, NineKeyTable.EMPTY,
            NineKeyTable.EMPTY, full, NineKeyAll.EMPTY,
        )
        val source = NineKeyLocalQuerySource(
            snapshotProvider = { snapshot },
            digitsEncoder = { null },
        )
        val words = source.query("43234", null, 32).map { it.text }
        assertEquals("河北", words.firstOrNull())
        assertTrue(words.contains("河北省"))
    }
}
