/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyFullTest {
    @Test fun exactSyllablesAreFilteredBeforeApplyingTheWordLimit() {
        val table = NineKeyFull.parse(sequenceOf(
            "326426=反感|fan'gan",
            "326426=方案|fang'an",
        ))
        assertEquals(listOf("方案"), table.spelledWords("fangan", 1, "fang'an"))
        assertEquals(listOf("反感"), table.spelledWords("fangan", 1))
    }

    @Test fun compactPackedIndexRemainsImmediatelyReadableAcrossRepeatedTrims() {
        val table = NineKeyFull.fromPacked(java.io.File("src/main/assets/lexicon/full.slx")
            .inputStream().use { PackedReadings.read(it) }, emptyMap())
        val cold = table.approximateBytes()
        assertEquals(null, table.readyPinyinOf("兴趣"))
        table.warmPinyinIndex()
        val resident = table.approximateBytes()
        assertTrue(resident - cold in 1L..(1L shl 20))
        repeat(4) {
            table.releaseReverseIndex()
            assertEquals("xing'qu", table.readyPinyinOf("兴趣"))
            assertEquals("xin'qu", table.readyPinyinOf("心曲"))
            assertTrue(table.readyWordLookup()?.invoke("杭州") == true)
            assertEquals(resident, table.approximateBytes())
        }
    }


    @Test fun stableMergePreservesBaseRowsAndFirstReading() {
        val table = NineKeyFull.parse(
            sequenceOf("94=一二|yi'er", "64=泥巴|ni'ba", "94=一二|yi'er", "64=一二|ni'ba"),
            sequenceOf("啊啊	a'a", "啊啊	a'a", "一二	yi'er", "做做	zuo'zuo")
        )
        assertEquals(listOf("啊啊","泥巴","一二","一二","一二","一二","做做"),
            (0 until table.wordCount).map { table.wordAt(it) })
        assertEquals("ni'ba", table.pinyinOf("一二"))
        assertEquals(4, table.warmPinyinIndex())
        val warm = table.approximateBytes()
        repeat(3) {
            table.releaseReverseIndex()
            assertTrue(table.approximateBytes() < warm)
            assertEquals("ni'ba", table.pinyinOf("一二"))
            assertEquals(warm, table.approximateBytes())
        }
        assertEquals(null, table.pinyinOf("无"))
    }

    @Test fun sortedMergeKeepsHomophonesAndResolvesHashCollisions() {
        val table = NineKeyFull.parse(
            sequenceOf("22=Aa|a'a|BB|a'b", "62694=满意|man'yi|满溢|man'yi"),
            sequenceOf("满意	man'yi", "蛮夷	man'yi")
        )
        assertEquals("a'a", table.pinyinOf("Aa"))
        assertEquals("a'b", table.pinyinOf("BB"))
        assertEquals(listOf("满意", "满溢", "蛮夷"), table.spelledWords("manyi"))
        assertEquals(5, table.warmPinyinIndex())
    }


    @Test fun sharedLetterLookupRejectsDigitCollisions() {
        val index = NineKeyFull.parse(sequenceOf("62694=满意|man'yi|南希|nan'xi|满溢|man'yi"))
        assertEquals(listOf("满意","满溢"),index.spelledWords("manyi"))
        assertEquals(listOf("南希"),index.spelledWords("nanxi"))
        assertEquals(listOf("满意"),index.spelledWords("manyi",1))
        assertEquals(emptyList<String>(),index.spelledWords("62694"))
    }

    private fun table() = NineKeyFull.parse(
        sequenceOf(
            "#t9-full v1",
            "53285394=可不可以|ke'bu'ke'yi",
            "5328539=可不可|ke'bu'ke",
            "2295=绷不住了|beng'bu'zhu'le",
        )
    )

    @Test
    fun exactLookupFindsFullPinyinRun() {
        val words = ArrayList<String>()
        val pinyins = ArrayList<String>()
        assertEquals(1, table().appendExact("53285394", words, pinyins, 12))
        assertEquals(listOf("可不可以"), words)
        assertEquals(listOf("ke'bu'ke'yi"), pinyins)
    }

    @Test
    fun prefixLookupFindsIncompleteRun() {
        val words = ArrayList<String>()
        // Both the exact key (可不可) and the longer completion (可不可以) are reachable.
        assertEquals(2, table().appendPrefix("5328539", words, null, 12))
        assertEquals(listOf("可不可", "可不可以"), words)
    }

    @Test
    fun prefixLookupRequiresFourDigits() {
        val words = ArrayList<String>()
        assertEquals(0, table().appendPrefix("532", words, null, 12))
        assertTrue(words.isEmpty())
    }

    @Test
    fun partialHintStopsAtTypedBoundary() {
        assertEquals("ke bu ke y", table().partialHint("5328539", "ke'bu'ke'yi"))
    }

    @Test
    fun bangBuZhuLeIsReachable() {
        val words = ArrayList<String>()
        assertEquals(1, table().appendExact("2295", words, null, 12))
        assertEquals("绷不住了", words.first())
    }
}
