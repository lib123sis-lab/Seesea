package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiSlotTest {
    @Test fun semanticFaceKeepsItsOwnTicketWithoutAnExtraPicker() {
        val suggestion = org.fcitx.fcitx5.android.input.candidates.horizontal.EmojiSuggestions
        for (code in listOf("nani", "jingdai", "wuyu", "xiexie", "ganga")) {
            val face = requireNotNull(suggestion.forInput(code, null))
            val (texts, indices) = EmojiSlot.pin(arrayOf("纳尼", "那你", face, "😊", "😂"),
                intArrayOf(0, 1, -99999, CandidateEmoji.ENTRY_INDEX, 3), semantic = face)
            assertArrayEquals(arrayOf("纳尼", face, "那你"), texts)
            assertEquals(-99999, indices[1])
        }
        assertEquals("那你", ExactPhrasePromotion.neighborParticle("nsni"))
        assertEquals(null, ExactPhrasePromotion.neighborParticle("nsnihao"))
    }


    private val emojiAux = -99_999

    private fun pin(
        texts: List<String>,
        indices: List<Int>,
    ): Pair<Array<String>, IntArray> =
        EmojiSlot.pin(texts.toTypedArray(), indices.toIntArray())

    @Test
    fun laughFaceMovesToTheSecondSlot() {
        val (texts, _) = pin(
            listOf("星爸", "辛巴", "🤣", "新八", "😊"),
            listOf(0, 1, emojiAux, 2, CandidateEmoji.ENTRY_INDEX),
        )
        assertArrayEquals(arrayOf("星爸", "🤣", "辛巴", "新八"), texts)
    }

    @Test
    fun otherEmojiAreDroppedFromTheChineseStrip() {
        val (texts, _) = pin(
            listOf("行吧", "🍟", "辛巴", "😊"),
            listOf(0, emojiAux, 1, CandidateEmoji.ENTRY_INDEX),
        )
        assertArrayEquals(arrayOf("行吧", "辛巴", "😊"), texts)
    }

    @Test
    fun singleEntryStaysAtTheTail() {
        val (texts, indices) = pin(
            listOf("你好", "世界", "😊"),
            listOf(0, 1, CandidateEmoji.ENTRY_INDEX),
        )
        assertArrayEquals(arrayOf("你好", "世界", "😊"), texts)
        assertEquals(CandidateEmoji.ENTRY_INDEX, indices.last())
    }

    @Test
    fun entryGlyphThatIsAlsoTheLaughIsDeduped() {
        // Recent emoji makes the entry chip 😂 while the suggestion chip is also 😂: only the
        // pinned laugh survives, the tail entry is dropped instead of showing a duplicate.
        val (texts, _) = pin(
            listOf("行吧", "😂", "😂"),
            listOf(0, emojiAux, CandidateEmoji.ENTRY_INDEX),
        )
        assertEquals(listOf("行吧", "😂"), texts.toList())
    }

    @Test
    fun xsAndXkConflictKeepsOneLaugh() {
        val (texts, _) = pin(
            listOf("对不起", "🤣", "😂", "😊"),
            listOf(0, emojiAux, emojiAux, CandidateEmoji.ENTRY_INDEX),
        )
        assertArrayEquals(arrayOf("对不起", "🤣"), texts)
    }

    @Test
    fun thinkingFaceMovesToTheSecondSlot() {
        // sk/sikao（九键 75）的 🤔 与笑类同规则：命中就占第 2 槽，而不是被当成噪声删掉。
        val (texts, _) = pin(
            listOf("思考", "思想", "🤔", "新八", "😊"),
            listOf(0, 1, emojiAux, 2, CandidateEmoji.ENTRY_INDEX),
        )
        assertArrayEquals(arrayOf("思考", "🤔", "思想", "新八"), texts)
    }

    @Test
    fun thinkingFaceWithoutPickerEntryStillPins() {
        val (texts, _) = pin(listOf("思考", "🤔"), listOf(0, emojiAux))
        assertArrayEquals(arrayOf("思考", "🤔"), texts)
    }

    @Test
    fun laughWinsWhenBothFacesArePresent() {
        // 两者同现时第 2 槽留给笑类，🤔 作为「非命中表情」被删，不出现两个表情并排。
        val (texts, _) = pin(
            listOf("对不起", "🤔", "🤣", "😊"),
            listOf(0, emojiAux, emojiAux, CandidateEmoji.ENTRY_INDEX),
        )
        assertArrayEquals(arrayOf("对不起", "🤣"), texts)
    }

    @Test
    fun stripWithoutEmojiIsLeftUntouched() {
        val input = listOf("你好", "拟好", "尼号")
        val (texts, _) = pin(input, listOf(0, 1, 2))
        assertArrayEquals(input.toTypedArray(), texts)
        assertTrue(texts.isNotEmpty())
    }
}
