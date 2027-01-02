package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.pinyin.SyllableCharIndex
import java.io.File
import org.fcitx.fcitx5.android.data.lm.WordBigram
import org.junit.Assert.*
import org.junit.Test

class NineKeyExactAssetTest {
    @Test fun shippedFuSurvivesSmallCacheThenExpandedLookupColdAndWarm() {
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        val table = File(assets, "pinyin/syllable-chars.tsv").bufferedReader().useLines {
            SyllableCharIndex.parseTable(it)
        }
        val index = SyllableCharIndex(table)
        val cold = index.chars("fu", 8) { 0f }
        val coldExtended = index.chars("fu", 24) { 0f }
        assertEquals(cold, coldExtended.take(8))
        assertTrue(coldExtended.contains("服"))
        index.clearCache()
        WordBigram.load(File(assets, "ranking/word-bigram.bin")).use { lm ->
            assertTrue(lm.isLoaded)
            val hot = index.chars("fu", 8, lm::unigram)
            val hotExtended = index.chars("fu", 24, lm::unigram)
            assertEquals(hot, hotExtended.take(8))
            assertTrue(hotExtended.contains("服"))
            assertEquals(hotExtended, index.chars("fu", 24, lm::unigram))
            assertTrue(index.cacheHits > 0)
            assertFalse(index.chars("du", 24, lm::unigram).contains("服"))
        }
    }
}
