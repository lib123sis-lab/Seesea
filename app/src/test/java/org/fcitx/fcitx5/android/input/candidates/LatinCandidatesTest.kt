package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 26 键中英混输：拉丁尾巴 -> 英文候选。
 *
 * 规则：精确字典命中优先，其次按用户输入的大小写原样上屏；纯拼音/纯数字不产生英文 chip；
 * 英文 chip 落在 LATIN 层，永远排在中文字段之后。
 */
class LatinCandidatesTest {
    @Test fun deviceExtractionCoversEveryPackagedEnglishGoldenRow() {
        val assets = java.io.File("src/main/assets")
        val dict = assets.resolve("usr/share/fcitx5/pinyin/t9-en.txt").readLines()
            .map { it.substringBefore('|').trim().lowercase() }.toSet()
        val parts = org.fcitx.fcitx5.android.data.pinyin.NineKeyPinyinModel.syllables()
        val rows = assets.resolve("eval/golden-candidates.tsv").readLines().map { it.split('\t') }
            .filter { it.getOrNull(3) == "english" }
        assertTrue(rows.size >= 77)
        for (row in rows) {
            val actual = LatinCandidates.extract(row[0], parts) { it.lowercase().takeIf(dict::contains) }
            // A canonical brand may lead, but the literal remains available.
            assertEquals(row[0], row[1], actual.firstOrNull()?.lowercase())
            assertTrue(row[0], row[1] in actual)
        }
    }

    @Test fun ambiguousEnglishRequiresAnExactWholeWordAndMultipleSyllables() {
        val parts = setOf("ca", "me", "ra", "xian", "an")
        fun read(raw: String) = LatinCandidates.extract(raw, parts) { it.lowercase() }
        assertEquals(listOf("camera", "Camera"), read("Camera"))
        assertTrue(read("xian").isEmpty())
        assertTrue(read("an").isEmpty())
        assertTrue(read("中camera").isEmpty())
        assertTrue(LatinCandidates.extract("camera", parts) { "cam" }.isEmpty())
    }


    private val syllables = setOf(
        "ni", "hao", "wo", "xi", "huan", "he", "shi", "jie", "xian",
        "chang", "cheng", "zhong", "guo",
    )
    private val dictionary = mapOf("hello" to "hello", "world" to "world")

    private fun extract(preedit: String) = LatinCandidates.extract(
        preedit = preedit,
        syllables = syllables,
        exactHit = { word ->
            dictionary.entries.firstOrNull { it.key.equals(word, ignoreCase = true) }?.value
        },
    )

    @Test
    fun exactDictionaryHitBecomesTheEnglishCandidate() {
        assertEquals(listOf("hello"), extract("hello"))
    }

    @Test
    fun typedCaseIsPreservedAlongsideTheDictionaryWord() {
        assertEquals(listOf("hello", "Hello"), extract("Hello"))
    }

    @Test
    fun asTypedFallbackIsUsedWhenTheDictionaryMisses() {
        assertEquals(listOf("helloo"), extract("helloo"))
    }

    @Test
    fun pinyinTailDoesNotGrowAnEnglishChip() {
        assertTrue(extract("nihao").isEmpty())
        assertTrue(extract("zhongguo").isEmpty())
    }

    @Test
    fun mixedPinyinAndEnglishKeepsTheUncommittedPrefix() {
        assertEquals(listOf("nihaohello"), extract("nihaohello"))
    }

    @Test
    fun dictionarySuffixKeepsTheWholeTypedWord() {
        // A suffix match must not silently discard the first part of the visible composition.
        val withMost = mapOf("hello" to "hello", "world" to "world", "most" to "most")
        val words = LatinCandidates.extract(
            preedit = "almost",
            syllables = syllables,
            exactHit = { word -> withMost.entries.firstOrNull { it.key.equals(word, true) }?.value },
        )
        assertEquals(listOf("almost"), words)
    }

    @Test
    fun chineseStillInThePreeditIsNotDropped() {
        assertEquals(listOf("你好hello"), extract("你好hello"))
    }

    @Test
    fun digitsBreakTheLatinTail() {
        assertTrue(extract("hello123").isEmpty())
        assertTrue(extract("123").isEmpty())
    }

    @Test
    fun blankPreeditHasNoEnglishCandidates() {
        assertTrue(extract("").isEmpty())
    }

    @Test
    fun latinIndexRangeIsStableAndDoesNotCollideWithOtherAuxBases() {
        assertEquals(-110_000, LatinCandidates.latinIndex(0))
        assertEquals(-110_001, LatinCandidates.latinIndex(1))
        assertTrue(LatinCandidates.isLatinIndex(-110_000))
        assertTrue(LatinCandidates.isLatinIndex(-110_001))
        assertFalse(LatinCandidates.isLatinIndex(-104_000)) // learned-word chips
        assertFalse(LatinCandidates.isLatinIndex(-103_000)) // sentence chips
        assertFalse(LatinCandidates.isLatinIndex(-99_998)) // emoji entry
    }

    @Test fun dictionaryBackedFullRunMovesAfterFirstChineseWithPairedIndex() {
        val latinIndex = LatinCandidates.latinIndex(0)
        val texts = arrayOf("你好", "很多中文", "更多中文", "nihaohello", "😊")
        val indices = intArrayOf(5, 7, 8, latinIndex, -99_998)
        val (ranked, rankedIndices) = LatinCandidates.promoteDictionaryBacked(texts, indices, setOf("nihaohello"))
        assertEquals(listOf("你好", "nihaohello", "很多中文", "更多中文", "😊"), ranked.toList())
        assertEquals(listOf(5, latinIndex, 7, 8, -99_998), rankedIndices.toList())
        assertEquals("nihaohello", ranked[1]) // what a tap commits, including the uncommitted prefix
    }

    @Test fun onlyDictionaryBackedOffersMoveAndPinyinNeverBecomesAnOffer() {
        val hits = { word: String -> dictionary[word.lowercase()] }
        assertTrue(LatinCandidates.candidates("nihao", syllables, hits).isEmpty())
        assertFalse(LatinCandidates.candidates("helloo", syllables, hits).single().dictionaryBacked)
        assertTrue(LatinCandidates.candidates("nihaohello", syllables, hits).single().dictionaryBacked)
        assertFalse(LatinCandidates.candidates("almost", syllables) { if (it == "most") "most" else null }.single().dictionaryBacked)
        assertFalse(LatinCandidates.candidates("nihaogo", syllables) { if (it == "go") "go" else null }.single().dictionaryBacked)
        val texts = arrayOf("你好", "更多", "helloo")
        val indices = intArrayOf(1, 2, LatinCandidates.latinIndex(0))
        val (unchanged, _) = LatinCandidates.promoteDictionaryBacked(texts, indices, emptySet())
        assertEquals(texts.toList(), unchanged.toList())
    }

    @Test fun twoConsonantInitialsLeaveRoomForChineseWords() {
        val latin = LatinCandidates.latinIndex(0)
        val texts = arrayOf("独特", "地铁", "冬天", "电梯", "dt")
        val indices = intArrayOf(3, 4, 5, 6, latin)
        val (ranked, rankedIndices) = LatinCandidates.promoteDictionaryBacked(texts, indices, setOf("dt"))
        assertEquals(listOf("独特", "地铁", "冬天", "电梯", "dt"), ranked.toList())
        assertEquals(listOf(3, 4, 5, 6, latin), rankedIndices.toList())
    }

    @Test fun promotionAlsoMakesEnglishReachableOnSingleSlotSecondPage() {
        val texts = arrayOf("你好", "较长中文", "hello")
        val indices = intArrayOf(1, 2, LatinCandidates.latinIndex(0))
        val (ranked, rankedIndices) = LatinCandidates.promoteDictionaryBacked(texts, indices, setOf("hello"))
        assertEquals("你好", ranked[0])
        assertEquals("hello", ranked[1])
        assertEquals(LatinCandidates.latinIndex(0), rankedIndices[1])
    }

    @Test fun onlyAnUnmodifiedWholeAsciiPreeditIsSafeToPublish() {
        assertTrue(LatinCandidates.safeComposition("nihaohello", "nihaohello"))
        assertFalse(LatinCandidates.safeComposition("你好hello", "hello"))
        assertFalse(LatinCandidates.safeComposition("ni haohello", "nihaohello"))
        assertFalse(LatinCandidates.safeComposition("ni'haohello", "ni'haohello"))
        assertFalse(LatinCandidates.safeComposition("", ""))
        assertTrue(LatinCandidates.safeComposition("hello", "hello")) // already reduced by engine
    }

    @Test fun engineSeparatedCompositionRequiresTheCompleteAppliedComposition() {
        val raw = "ni hao he llo"
        assertTrue(LatinCandidates.safeComposition(raw, "nihaohello", "nihaohello"))
        assertFalse(LatinCandidates.safeComposition(raw, "nihaohello"))
        assertFalse(LatinCandidates.safeComposition(raw, "nihaohello", "hello"))
        assertFalse(LatinCandidates.safeComposition(" ni hao", "nihao", "nihao"))
        assertFalse(LatinCandidates.safeComposition("ni hao ", "nihao", "nihao"))
        assertFalse(LatinCandidates.safeComposition("ni  hao", "nihao", "nihao"))
        assertFalse(LatinCandidates.safeComposition("ni'hao hello", "nihaohello", "nihaohello"))
        assertFalse(LatinCandidates.safeComposition("你好 he llo", "hello", "hello"))
        assertFalse(LatinCandidates.safeComposition("ni-hao hello", "nihaohello", "nihaohello"))
        assertFalse(LatinCandidates.safeComposition("ni3 hao", "nihao", "nihao"))
        assertFalse(LatinCandidates.safeComposition(raw, "hello", "hello"))
    }

    @Test fun separatedCompositionMustStillMatchOnTap() {
        val connection = Any()
        val index = LatinCandidates.latinIndex(0)
        val ticket = LatinCandidates.Ticket(1, 2, 3, connection, "ni hao he llo", index, "nihaohello")
        fun valid(host: String?) = LatinCandidates.current(ticket, 1, 2, 3, connection,
            "ni hao he llo", "nihaohello", true, arrayOf("你好", "nihaohello"),
            intArrayOf(5, index), host)
        assertTrue(valid("nihaohello"))
        assertFalse(valid(null))
        assertFalse(valid("hello"))
    }

    @Test fun separatedCompositionCanUseTheVisibleEnginePanelWithoutAHostSpan() {
        val raw = "ni hao he llo"
        assertTrue(LatinCandidates.safeComposition(raw, "nihaohello", panelVisible = true))
        assertFalse(LatinCandidates.safeComposition(raw, "nihaohello", panelVisible = false))
        assertFalse(LatinCandidates.safeComposition("ni'hao hello", "nihaohello", panelVisible = true))
        assertFalse(LatinCandidates.safeComposition("你好 hello", "hello", panelVisible = true))
        fun visible(rawShown: String? = raw, textShown: String = "nihaohello",
                    partial: Boolean = false, current: Boolean = true) =
            LatinCandidates.visiblePanelMatches(raw, "nihaohello", rawShown, textShown, partial, current)
        assertTrue(visible())
        assertFalse(visible(rawShown = null))
        assertFalse(visible(rawShown = "hao he llo"))
        assertFalse(visible(textShown = "hello"))
        assertFalse(visible(partial = true))
        assertFalse(visible(current = false))
        val connection = Any()
        val index = LatinCandidates.latinIndex(0)
        val ticket = LatinCandidates.Ticket(1, 2, 3, connection, raw, index, "nihaohello", 4)
        fun tap(current: Long = 4, shown: Boolean = true) = LatinCandidates.current(
            ticket, 1, 2, 3, connection, raw, "nihaohello", true,
            arrayOf("你好", "nihaohello"), intArrayOf(5, index), null, shown, current)
        assertTrue(tap())
        assertFalse(tap(current = 5))
        assertFalse(tap(shown = false))
    }
    @Test fun tapMustStillMatchTheBoundEditorAndDisplayedCandidate() {
        val connection = Any()
        val index = LatinCandidates.latinIndex(0)
        val ticket = LatinCandidates.Ticket(1, 2, 3, connection, "nihaohello", index, "nihaohello")
        fun valid(session: Long = 1, generation: Long = 2, revision: Long = 3,
                  currentConnection: Any? = connection, raw: String = "nihaohello", panel: String = raw,
                  visible: Boolean = true, text: String = "nihaohello"): Boolean =
            LatinCandidates.current(ticket, session, generation, revision, currentConnection, raw, panel,
                visible, arrayOf("你好", text), intArrayOf(5, index))
        assertTrue(valid())
        assertFalse(valid(session = 2))
        assertFalse(valid(generation = 3))
        assertFalse(valid(revision = 4))
        assertFalse(valid(currentConnection = Any()))
        assertFalse(valid(raw = "nihaoworld"))
        assertFalse(valid(panel = "hello"))
        assertFalse(valid(visible = false))
        assertFalse(valid(text = "hello"))
    }

    @Test
    fun englishNeverOutranksChineseInTheStrip() {
        val ranked = CandidateLayers.rank(
            listOf(
                Ranked("hello", Layer.LATIN, 0.0),
                Ranked("你好", Layer.SENTENCE, 0.0),
            )
        )
        assertEquals(listOf("你好", "hello"), ranked.map { it.text })
    }

    @Test
    fun remainderFilterIgnoresPureEnglishRemainders() {
        // 你好hello: committed Chinese, no committed pinyin code -> english must survive.
        assertFalse(
            CandidateRemainderFilter.shouldDrop(
                candidate = "hello",
                committedText = "你好",
                committedCode = "",
                remainingCode = "hello",
            )
        )
        // Even a re-spelling that contains the committed head is kept when the head has no pinyin.
        assertFalse(
            CandidateRemainderFilter.shouldDrop(
                candidate = "候选输出",
                committedText = "候选",
                committedCode = "",
                remainingCode = "shuchu",
            )
        )
    }

    @Test
    fun mixedLatinAndSpacedWordsUseTheTrailingRun() {
        assertEquals(listOf("hello world"), extract("hello world"))
    }
}
