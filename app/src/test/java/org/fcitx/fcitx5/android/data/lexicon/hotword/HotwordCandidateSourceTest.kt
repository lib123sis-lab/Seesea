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

import org.fcitx.fcitx5.android.core.candidates.CandidateKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HotwordCandidateSourceTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun root(): File = temp.newFolder("hotword")

    private fun repository(vararg lines: String): HotwordRepository {
        val root = root()
        writePackDir(root, words = HotwordTestFixtures.wordsText(*lines))
        return HotwordRepository(root)
    }

    @Test
    fun xingbaReturnsThePackedWord() {
        val repository = repository("行吧\txingba\t1.0\t网络")
        val source = HotwordCandidateSource.from { repository }
        val hits = source.query("xingba", 8)
        assertEquals(listOf("行吧"), hits.map { it.text })
        assertEquals(CandidateKind.HORIZONTAL_TABLE, hits.single().kind)
        assertEquals("hotword", hits.single().source)
        assertEquals(HotwordCandidateSource.DEFAULT_PRIORITY, hits.single().priority)
    }

    @Test
    fun matchesPrefixesNotOnlyExactCodes() {
        val repository = repository("行吧\txingba\t1.0\t网络", "星巴克\txingbake\t1.5\t品牌")
        val source = HotwordCandidateSource.from { repository }
        assertEquals(listOf("星巴克", "行吧"), source.query("xingb", 8).map { it.text })
        assertEquals(2, source.query("xing", 8).size)
    }

    @Test
    fun respectsTheLimit() {
        val repository = repository("行吧\txingba\t1.0\t网络", "星巴克\txingbake\t1.5\t品牌")
        val source = HotwordCandidateSource.from { repository }
        assertEquals(listOf("星巴克"), source.query("xing", 1).map { it.text })
        assertTrue(source.query("xing", 0).isEmpty())
    }

    @Test
    fun emptyOrNonPinyinPrefixReturnsNoHits() {
        val repository = repository("行吧\txingba\t1.0\t网络")
        val source = HotwordCandidateSource.from { repository }
        assertTrue(source.query("", 8).isEmpty())
        assertTrue(source.query("123", 8).isEmpty())
        assertTrue(source.query("xing ba", 8).isEmpty())
    }

    @Test
    fun customPriorityIsApplied() {
        val repository = repository("行吧\txingba\t1.0\t网络")
        val default = HotwordCandidateSource.from { repository }
        assertEquals(HotwordCandidateSource.DEFAULT_PRIORITY, default.query("xingba", 8).single().priority)
        val low = HotwordCandidateSource(
            lookup = { _, _ -> listOf(Hotword("行吧", "xingba", 1.0f, HotwordCategory.NETWORK)) },
            priority = 3,
        )
        assertEquals(3, low.query("xingba", 8).single().priority)
    }

    @Test
    fun missingRepositoryProducesNoHits() {
        val source = HotwordCandidateSource.from { null }
        assertTrue(source.query("xingba", 8).isEmpty())
    }
}
