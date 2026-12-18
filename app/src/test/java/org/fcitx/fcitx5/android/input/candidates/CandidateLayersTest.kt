package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.candidates.CandidateRanker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateLayersTest {

    private fun r(text: String, layer: Layer, score: Double = 0.0) = Ranked(text, layer, score)

    @Test
    fun layerOrderIsFixed() {
        val merged = CandidateLayers.merge(
            listOf(
                r("😊", Layer.EMOJI),
                r("hangzhou", Layer.LATIN),
                r("汉州", Layer.CORRECTION),
                r("zh", Layer.ABBREV),
                r("组合句", Layer.SENTENCE_FALLBACK, 1.0),
                r("han", Layer.PREFIX),
                r("杭州", Layer.REMAINDER),
                r("含", Layer.SENTENCE),
            )
        )
        assertEquals(
            listOf("含", "杭州", "han", "组合句", "zh", "汉州", "hangzhou", "😊"),
            merged.map { it.text }
        )
    }

    @Test
    fun withinOneLayerHigherScoreWinsAndTiesKeepIncomingOrder() {
        val merged = CandidateLayers.merge(
            listOf(
                r("low", Layer.PREFIX, 0.1),
                r("tieA", Layer.PREFIX, 0.5),
                r("tieB", Layer.PREFIX, 0.5),
            )
        )
        assertEquals(listOf("tieA", "tieB", "low"), merged.map { it.text })
    }

    @Test
    fun duplicateTextKeepsTheHigherLayer() {
        val merged = CandidateLayers.merge(
            listOf(
                r("杭州", Layer.PREFIX, 5.0),
                r("杭州", Layer.SENTENCE, 0.0),
                r("汉州", Layer.PREFIX),
            )
        )
        assertEquals(2, merged.size)
        assertEquals("杭州", merged[0].text)
        assertEquals(Layer.SENTENCE, merged[0].layer)
    }

    @Test
    fun duplicateWithinOneLayerKeepsTheHighestScore() {
        val merged = CandidateLayers.merge(
            listOf(
                r("杭州", Layer.SENTENCE, 0.2),
                r("含", Layer.SENTENCE, 0.4),
                r("杭州", Layer.SENTENCE, 0.9),
            )
        )
        assertEquals(listOf("杭州", "含"), merged.map { it.text })
        assertEquals(0.9, merged[0].score, 0.0)
    }

    @Test
    fun emojiOnlyEverAppearAtTheTail() {
        val merged = CandidateLayers.merge(
            listOf(
                r("😊", Layer.EMOJI),
                r("杭州", Layer.SENTENCE),
                r("🎉", Layer.EMOJI),
                r("汉州", Layer.PREFIX),
            )
        )
        assertEquals(listOf("杭州", "汉州", "😊", "🎉"), merged.map { it.text })
    }

    @Test
    fun latinCandidatesSitAfterChineseOnes() {
        val merged = CandidateLayers.merge(
            listOf(
                r("hangzhou", Layer.LATIN),
                r("hang", Layer.LATIN),
                r("杭州", Layer.SENTENCE),
            )
        )
        assertEquals(listOf("杭州", "hangzhou", "hang"), merged.map { it.text })
    }

    @Test
    fun rankerScoresOnlyTheChineseEngineLayers() {
        val ranker = CandidateRanker { _, text -> if (text == "杭州") 0.9 else 0.0 }
        val merged = CandidateLayers.rank(
            listOf(
                r("含", Layer.SENTENCE),
                r("杭州", Layer.SENTENCE),
                r("hangzhou", Layer.LATIN, 0.0),
            ),
            "hangzhou",
            ranker,
        )
        assertEquals(listOf("杭州", "含", "hangzhou"), merged.map { it.text })
    }

    @Test
    fun brokenOrMissingRankerKeepsTheIncomingOrder() {
        val input = listOf(r("含", Layer.SENTENCE), r("杭州", Layer.SENTENCE))
        assertEquals(listOf("含", "杭州"), CandidateLayers.rank(input, "hangzhou", null).map { it.text })
        val throwing = CandidateRanker { _, _ -> throw IllegalStateException("boom") }
        assertEquals(listOf("含", "杭州"), CandidateLayers.rank(input, "hangzhou", throwing).map { it.text })
        val nan = CandidateRanker { _, _ -> Double.NaN }
        assertEquals(listOf("含", "杭州"), CandidateLayers.rank(input, "hangzhou", nan).map { it.text })
    }

    @Test
    fun emptyAndSingleInputDoNotCrash() {
        assertTrue(CandidateLayers.merge(emptyList()).isEmpty())
        assertEquals(listOf("杭州"), CandidateLayers.merge(listOf(r("杭州", Layer.SENTENCE))).map { it.text })
        assertTrue(CandidateLayers.rank(emptyList(), "", null).isEmpty())
        assertTrue(CandidateLayers.merge(listOf(r("  ", Layer.SENTENCE))).isEmpty())
    }

    @Test
    fun phraseWithScoreOneBeatsTheEngineSentenceCandidate() {
        val input = listOf(
            r("星爸", Layer.SENTENCE),
            r("行吧", Layer.SENTENCE, 1.0),
            r("辛巴", Layer.PREFIX),
            r("新八", Layer.PREFIX),
        )
        assertEquals(
            listOf("行吧", "星爸", "辛巴", "新八"),
            CandidateLayers.rank(input).map { it.text }
        )
    }
}
