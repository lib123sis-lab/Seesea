// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.fcitx.fcitx5.android.data.pinyin.NineKeyPinyinModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the same bundled word inventory and pinyin syllables used by the candidate strip. */
class LatinCandidatesBundledDictionaryTest {
    @Test fun bundledDictionaryAndSyllablesSupportConservativeMixedInput() {
        val path = "src/main/assets/usr/share/fcitx5/pinyin/t9-en.txt"
        val asset = requireNotNull(listOf(File(path), File("app", path)).firstOrNull(File::isFile))
        val words = asset.useLines { lines ->
            lines.map { it.trim().substringBefore('|').trim() }
                .filter { it.isNotEmpty() && it.all { c -> c in 'a'..'z' || c in 'A'..'Z' } }
                .take(40_000).map { it.lowercase() }.toSet()
        }
        val hit = { word: String -> word.lowercase().takeIf { it in words } }
        val syllables = NineKeyPinyinModel.syllables()
        val mixed = LatinCandidates.candidates("nihaohello", syllables, hit).single()
        assertEquals("nihaohello", mixed.text)
        assertTrue(mixed.dictionaryBacked)
        assertTrue(LatinCandidates.candidates("hello", syllables, hit).single().dictionaryBacked)
        assertTrue(LatinCandidates.candidates("nihao", syllables, hit).isEmpty())
        assertFalse(LatinCandidates.candidates("zzhello", syllables, hit).single().dictionaryBacked)
        assertFalse(LatinCandidates.candidates("nihaogo", syllables, hit).single().dictionaryBacked)
    }
}
