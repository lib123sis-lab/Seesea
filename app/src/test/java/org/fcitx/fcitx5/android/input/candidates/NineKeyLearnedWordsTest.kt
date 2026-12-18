package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NineKeyLearnedWordsTest {

    @Test
    fun learnedWordsMissingFromThePoolAreAdded() {
        val out = NineKeyLearnedWords.missing("cl", setOf("陈", "吃了"), listOf("陈隆", "陈龙"))
        assertEquals(listOf("陈隆", "陈龙"), out)
    }

    @Test
    fun wordsAlreadyInThePoolAreNotDuplicated() {
        val out = NineKeyLearnedWords.missing("cl", setOf("陈隆"), listOf("陈隆", "陈龙"))
        assertEquals(listOf("陈龙"), out)
    }

    @Test
    fun emptyInputContributesNothing() {
        assertTrue(NineKeyLearnedWords.missing("", setOf("陈"), listOf("陈隆")).isEmpty())
    }

    @Test
    fun injectionIsCappedAndDeduplicated() {
        val learned = List(9) { "词$it" } + listOf("词0")
        val out = NineKeyLearnedWords.missing("cl", emptySet(), learned)
        assertEquals(NineKeyLearnedWords.MAX_INJECTED, out.size)
        assertEquals(out.size, out.distinct().size)
    }
}
