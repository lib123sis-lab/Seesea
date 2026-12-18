/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lm

import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.input.candidates.CandidateLayers
import org.fcitx.fcitx5.android.core.candidates.CandidateRanker
import org.fcitx.fcitx5.android.input.candidates.CompositeCandidateScore
import org.fcitx.fcitx5.android.input.candidates.Layer
import org.fcitx.fcitx5.android.input.candidates.Ranked
import org.fcitx.fcitx5.android.input.candidates.sentence.NativeSentencePresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CharBigramRankingInstrumentedTest {
    @Before
    fun loadPackagedModel() {
        WordBigramProvider.install(InstrumentationRegistry.getInstrumentation().targetContext)
        assertTrue(WordBigramProvider.get()?.isLoaded == true)
    }

    @Test
    fun supportedSentenceBreaksATieBetweenExactReadings() {
        val supported = "你现在有空吗"
        val unsupported = "你先在有空吗"
        val preedit = "nixianzaiyoukongma"
        val ranker = CandidateRanker { code, text ->
            CompositeCandidateScore.compose(
                base = 0.0,
                preeditLength = code.length,
                textLength = text.length,
                coherence = CharBigramScorer.coherence(text),
                adaptiveBonus = 0.0,
                exactReading = true,
                singleSyllableInput = false,
            )
        }
        val ordered = CandidateLayers.rank(
            listOf(Ranked(unsupported, Layer.PREFIX), Ranked(supported, Layer.PREFIX)),
            preedit,
            ranker,
        )
        assertEquals(listOf(supported, unsupported), ordered.map { it.text })
    }

    @Test
    fun backupRequiresEvidenceAtItsChangedCharacters() {
        assertTrue(!CharBigramScorer.supportsChangedPair("我一会儿就到", "握一会儿就到"))
        assertTrue(!CharBigramScorer.supportsChangedPair("我真的很开心", "我真得很开心"))
        assertTrue(CharBigramScorer.supportsChangedPair("你先在有空吗", "你现在有空吗"))
    }

    @Test
    fun packagedModelKeepsTheVerifiedSentenceOnTheFirstRowWithoutANativePrefix() {
        val original = "你现在有空吗"
        val alternatives = listOf("你先在有空吗", "你现在诱空吗")
        val presentation = NativeSentencePresentation.fromExactReadings(
            listOf(original), alternatives, CharBigramScorer::supportsChangedPair
        )
        assertEquals(setOf(original), presentation.focusedFirstPage(
            listOf(original) + alternatives, sequenceOf(original, "理想", "立项")
        ))
        assertEquals(alternatives, presentation.words)
    }
    @Test
    fun unsupportedPairsDoNotActLikeCertainTransitions() {
        val known = CharBigramScorer.coherence("你好")
        assertTrue("A known pair must give a positive bounded signal", known > 0.0 && known <= 1.0)
        assertEquals(0.0, CharBigramScorer.coherence("龘龘"), 0.0)
        assertEquals(known / 2, CharBigramScorer.coherence("你好龘"), 1e-9)
    }
}
