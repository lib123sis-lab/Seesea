/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.sentence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeSentencePresentationTest {
    private val anchor = "我一会儿就到"
    private val alternative = "握一会儿就到"

    @Test
    fun anUnsupportedBackupMakesRoomForTheLongestAvailablePrefix() {
        val presentation = NativeSentencePresentation(anchor, listOf(alternative), setOf(alternative))
        assertEquals("我一", presentation.preferredPrefix(sequenceOf(anchor, "我", "我一", "我以")))
        assertEquals(listOf(alternative), presentation.words)
    }

    @Test
    fun aNativeBackupIsScoredWithoutAddingItAgain() {
        val sameReading = "我以会儿就到"
        val presentation = NativeSentencePresentation.fromExactReadings(
            listOf(anchor, alternative),
            listOf(sameReading),
        ) { first, backup -> first == anchor && backup == sameReading }

        assertEquals(anchor, presentation.anchor)
        assertEquals(setOf(alternative), presentation.unsupported)
        assertEquals(listOf(sameReading), presentation.words)
        assertEquals("我一", presentation.preferredPrefix(sequenceOf(anchor, alternative, "我一")))
    }

    @Test
    fun currentSnapshotMustContainAnchorAndPrefix() {
        val presentation = NativeSentencePresentation(anchor, listOf(alternative), setOf(alternative))
        assertNull(presentation.preferredPrefix(sequenceOf("我一", "我")))
        assertNull(presentation.preferredPrefix(sequenceOf(anchor, "沃一")))
        assertNull(presentation.copy(unsupported = emptySet()).preferredPrefix(sequenceOf(anchor, "我一")))
    }

    @Test
    fun missingPrefixOnlyFocusesTheStripWhenTheOriginalHasPositiveEvidence() {
        val original = "你现在有空吗"
        val weak = "你先在有空吗"
        val supported = "你现在有空嘛"
        val snapshot = listOf(original, weak, supported, "理想")
        val presentation = NativeSentencePresentation.fromExactReadings(
            listOf(original),
            listOf(weak, supported),
        ) { _, replacement -> replacement != weak }

        assertEquals(
            setOf(original, supported),
            presentation.focusedFirstPage(snapshot, sequenceOf(original, "理想"))
        )
        assertNull(presentation.focusedFirstPage(snapshot + "你", sequenceOf(original, "你", "理想")))
        assertNull(presentation.focusedFirstPage(snapshot - original, sequenceOf("理想")))
        val reordered = listOf("您现在有空吗") + snapshot
        assertNull(presentation.focusedFirstPage(reordered, sequenceOf(original, weak)))
        assertEquals(listOf(weak, supported), presentation.words)

        val noPositiveEvidence = NativeSentencePresentation.fromExactReadings(listOf(original), listOf(weak)) { _, _ -> false }
        assertNull(noPositiveEvidence.focusedFirstPage(snapshot, sequenceOf(original, "理想")))
    }

    @Test
    fun dictionaryPrefixReseatsOnlyTheVerifiedTail() {
        val code = "nixianzaiyoukongma"
        val readings = mapOf("你现在有" to "ni'xian'zai'you'kong", "你现在" to "ni'xian'zai")
        val prefix = VerifiedSentencePrefix.find("你现在有空吗", code, readings::get)
        assertEquals("你现在", prefix?.text)
        assertEquals("youkongma", prefix?.remaining)
        assertEquals(true, prefix?.matchesComposition("ni xian zai you kong ma"))
        assertEquals(false, prefix?.matchesComposition("ni xian za iyou kong ma"))
        assertEquals(false, prefix?.matchesComposition("nixianzaiyoukongm"))
        assertNull(VerifiedSentencePrefix.find("你现在有空吗", code) { null })
    }
}
