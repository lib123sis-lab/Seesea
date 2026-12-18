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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Guards the generated assets against drifting away from the Kotlin parser: the shipped
 * `merged.tsv` must parse, and the shipped zip must survive a full install + lookup round trip.
 */
class HotwordAssetTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun asset(path: String): File {
        val candidates = listOf(File("src/main/assets/$path"), File("app/src/main/assets/$path"))
        return candidates.firstOrNull { it.isFile }
            ?: error("asset not found: $path (cwd=${File(".").absolutePath})")
    }

    @Test
    fun shippedMergedTableParses() {
        val entries = HotwordTsv.parse(asset("hotword/merged.tsv").readText(Charsets.UTF_8))
        assertNotNull(entries)
        val words = entries!!
        assertTrue("expected at least 5000 builtin hotwords, got ${words.size}", words.size >= 5000)
        assertTrue(words.any { it.word == "行吧" && it.pinyin == "xingba" })
        // The expanded table must keep the curated entertainment / general buckets alive.
        assertTrue(words.any { it.category == HotwordCategory.WORK })
        assertTrue(words.any { it.category == HotwordCategory.GENERAL })
        assertTrue(words.any { it.word == "原神" && it.category == HotwordCategory.WORK })
    }

    @Test
    fun shippedZipInstallsAndResolvesWords() {
        val root = temp.newFolder("hotword")
        val result = HotwordPackInstaller.install(root, asset("hotword/hotword-pack-v1.zip"))
        assertTrue("install failed: $result", result is HotwordPackInstallResult.Installed)
        val repository = HotwordRepository(root)
        assertTrue(repository.lookup("xingba").any { it.word == "行吧" })
        assertTrue(repository.entries().size >= 5000)
    }
}
