/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.data.lexicon.hotword

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HotwordRepositoryTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun root(): File = temp.newFolder("hotword")

    @Test
    fun userPackWordsWinOverTheBuiltinTable() {
        val root = root()
        writePackDir(root, words = packWords("行吧\txingba\t1.0\t网络", "星巴克\txingbake\t1.5\t品牌"))
        val repository = HotwordRepository(
            root,
            builtin = {
                listOf(
                    Hotword("行吧", "xingba", 0.5f, HotwordCategory.NETWORK),
                    Hotword("星光", "xingguang", 0.8f, HotwordCategory.NETWORK),
                )
            }
        )
        // Both tables know 行吧, but only the pack version survives the dedupe.
        assertTrue(repository.lookup("xingba").any { it.word == "行吧" })
        assertEquals(1.0f, repository.lookup("xingba").first { it.word == "行吧" }.weight)
        assertEquals(listOf("行吧"), repository.lookupExact("xingba", 3).map { it.word })
        assertEquals(1.0f, repository.lookupExact("xingba", 1).single().weight)
        assertEquals(listOf("星巴克"), repository.lookupExact("xingbake", 3).map { it.word })
        // Words the pack does not contain fall through to the builtin table.
        assertEquals(listOf("星光"), repository.lookup("xingguang").map { it.word })
    }

    @Test
    fun brokenPackFallsBackToTheBuiltinTable() {
        val root = root()
        val dir = File(root, HotwordTestFixtures.DEFAULT_ID)
        dir.mkdirs()
        File(dir, HotwordPackFormats.MANIFEST_FILE).writeText("{not json", Charsets.UTF_8)
        File(dir, HotwordPackFormats.WORDS_FILE).writeBytes(HotwordTestFixtures.DEFAULT_WORDS)
        val repository = HotwordRepository(
            root,
            builtin = { listOf(Hotword("行吧", "xingba", 0.9f, HotwordCategory.NETWORK)) }
        )
        assertEquals(
            HotwordPackState.Broken(HotwordPackProblem.BAD_MANIFEST),
            repository.packs().single().state
        )
        assertTrue(repository.lookup("xingba").any { it.word == "行吧" })
        assertEquals(0.9f, repository.lookup("xingba").first { it.word == "行吧" }.weight)
    }

    @Test
    fun packWithMissingWordsFallsBackToTheBuiltinTable() {
        val root = root()
        val dir = File(root, HotwordTestFixtures.DEFAULT_ID)
        dir.mkdirs()
        File(dir, HotwordPackFormats.MANIFEST_FILE).writeText(HotwordTestFixtures.manifestJson(), Charsets.UTF_8)
        val repository = HotwordRepository(
            root,
            builtin = { listOf(Hotword("行吧", "xingba", 0.7f, HotwordCategory.NETWORK)) }
        )
        assertEquals(
            HotwordPackState.Broken(HotwordPackProblem.MISSING_WORDS),
            repository.packs().single().state
        )
        assertTrue(repository.lookup("xingba").any { it.word == "行吧" })
    }

    @Test
    fun lookupOrdersByWeightDescending() {
        val root = root()
        writePackDir(root, words = packWords("行吧\txingba\t1.0\t网络", "星巴克\txingbake\t1.5\t品牌", "星光\txingguang\t0.4\t网络"))
        val repository = HotwordRepository(root)
        assertEquals(listOf("星巴克", "行吧", "星光"), repository.lookup("xing").map { it.word })
    }

    @Test
    fun lookupRespectsTheLimit() {
        val root = root()
        writePackDir(root, words = packWords("行吧\txingba\t1.0\t网络", "星巴克\txingbake\t1.5\t品牌"))
        val repository = HotwordRepository(root)
        assertEquals(listOf("星巴克"), repository.lookup("xing", limit = 1).map { it.word })
        assertTrue(repository.lookup("xing", limit = 0).isEmpty())
    }

    @Test
    fun lookupRejectsNonPinyinPrefixes() {
        val root = root()
        writePackDir(root, words = packWords("行吧\txingba\t1.0\t网络"))
        val repository = HotwordRepository(root)
        assertTrue(repository.lookup("").isEmpty())
        assertTrue(repository.lookup("xing ba").isEmpty())
        assertTrue(repository.lookup("123").isEmpty())
        assertEquals(listOf("行吧"), repository.lookup("XINGBA").map { it.word })
    }

    @Test
    fun uninstallRejectsUnknownAndTraversalIds() {
        val repository = HotwordRepository(root())
        assertFalse(repository.uninstall("missing-pack"))
        assertFalse(repository.uninstall("../escape"))
    }

    @Test
    fun activePackPrefersTheNewerVersion() {
        val root = root()
        writePackDir(
            root,
            words = packWords("行吧\txingba\t1.0\t网络"),
            manifest = HotwordTestFixtures.manifestJson(id = "pack-a", version = "1.2.0", words = packWords("行吧\txingba\t1.0\t网络"), wordCount = 1),
            id = "pack-a",
        )
        writePackDir(
            root,
            words = packWords("行吧\txingba\t1.0\t网络"),
            manifest = HotwordTestFixtures.manifestJson(id = "pack-b", version = "1.9.0", words = packWords("行吧\txingba\t1.0\t网络"), wordCount = 1),
            id = "pack-b",
        )
        assertEquals("pack-b", HotwordRepository(root).activePack()?.id)
    }

    @Test
    fun reloadPicksUpANewlyInstalledPack() {
        val root = root()
        val repository = HotwordRepository(root)
        assertTrue(repository.lookup("xingba").isEmpty())
        writePackDir(root, words = packWords("行吧\txingba\t1.0\t网络"))
        assertTrue(repository.lookup("xingba").isEmpty()) // snapshot is still the empty one
        repository.reload()
        assertTrue(repository.lookup("xingba").any { it.word == "行吧" })
    }

    @Test
    fun entriesMergeUserAndBuiltinWithoutDuplicates() {
        val root = root()
        writePackDir(root, words = packWords("行吧\txingba\t1.0\t网络"))
        val repository = HotwordRepository(
            root,
            builtin = { listOf(Hotword("行吧", "xingba", 0.4f, HotwordCategory.NETWORK), Hotword("杭州", "hangzhou", 1.1f, HotwordCategory.PLACE)) }
        )
        assertEquals(listOf("行吧", "杭州"), repository.entries().map { it.word })
    }

    private fun packWords(vararg lines: String): ByteArray = HotwordTestFixtures.wordsText(*lines)
}
