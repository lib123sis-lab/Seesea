package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CommonPhrasesTest {

    @Before
    fun setUp() {
        CommonPhrases.clear()
    }

    @Test
    fun builtinTableAnswersTheAcceptancePhrase() {
        CommonPhrases.install(
            mapOf("xingba" to listOf("行吧"), "haoba" to listOf("好吧"))
        )
        assertEquals(listOf("行吧"), CommonPhrases.lookup("xingba"))
        assertEquals(listOf("好吧"), CommonPhrases.lookup("haoba"))
    }

    @Test
    fun lookupNormalizesCaseSpacesAndApostrophes() {
        CommonPhrases.install(mapOf("xingba" to listOf("行吧"), "haoba" to listOf("好吧")))
        assertEquals(listOf("行吧"), CommonPhrases.lookup(" Xing Ba "))
        assertEquals(listOf("好吧"), CommonPhrases.lookup("hao'ba"))
        assertEquals(listOf("行吧"), CommonPhrases.lookup("XINGBA"))
    }

    @Test
    fun unknownPinyinReturnsNothing() {
        CommonPhrases.install(mapOf("xingba" to listOf("行吧")))
        assertTrue(CommonPhrases.lookup("xingbaba").isEmpty())
        assertTrue(CommonPhrases.lookup("").isEmpty())
    }

    @Test
    fun lookupHonoursTheMaxParameter() {
        CommonPhrases.install(mapOf("aa" to listOf("一", "二", "三", "四")))
        assertEquals(listOf("一", "二", "三"), CommonPhrases.lookup("aa"))
        assertEquals(listOf("一", "二"), CommonPhrases.lookup("aa", max = 2))
    }

    @Test
    fun parseSkipsCommentsAndMalformedLinesAndDeduplicates() {
        val parsed = CommonPhrases.parse(
            sequenceOf(
                "# pinyin\tword",
                "",
                "xingba\t行吧",
                "xingba\t行吧",
                "haoba\t好吧",
                "badline",
                "haoba\t",
                "   ",
            )
        )
        assertEquals(listOf("行吧"), parsed["xingba"])
        assertEquals(listOf("好吧"), parsed["haoba"])
        assertFalse(parsed.containsKey("badline"))
    }

    @Test
    fun installReplacesTheTableAndClearEmptiesIt() {
        CommonPhrases.install(mapOf("aa" to listOf("甲")))
        assertEquals(listOf("甲"), CommonPhrases.lookup("aa"))
        CommonPhrases.install(mapOf("bb" to listOf("乙")))
        assertTrue(CommonPhrases.lookup("aa").isEmpty())
        assertEquals(listOf("乙"), CommonPhrases.lookup("bb"))
        CommonPhrases.clear()
        assertTrue(CommonPhrases.lookup("bb").isEmpty())
    }

    @Test
    fun installDropsBlankWordsAndEmptyBuckets() {
        CommonPhrases.install(mapOf("aa" to listOf(" ", "", "丙"), "bb" to emptyList()))
        assertEquals(listOf("丙"), CommonPhrases.lookup("aa"))
        assertTrue(CommonPhrases.lookup("bb").isEmpty())
    }

    @Test
    fun assetPathMatchesTheRankingContract() {
        assertEquals("ranking/common-phrases.tsv", CommonPhrases.ASSET_PATH)
        assertEquals(3, CommonPhrases.MAX_RESULTS)
    }
}
