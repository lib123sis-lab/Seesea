package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * m02387 A: English sentence habits are a pure local rule; these cases pin the contract the
 * input service and the auxiliary chips rely on.
 */
class EnglishHabitTest {

    private val caps = EnglishHabit.CAP_SENTENCES

    @Test
    fun capitalizesFirstLetterAtSentenceStart() {
        assertEquals("Hello", EnglishHabit.apply("hello", "", caps))
    }

    @Test
    fun keepsLowercaseWhenTheEditorDidNotAskForCaps() {
        assertEquals("hello", EnglishHabit.apply("hello", "", 0))
    }

    @Test
    fun capitalizesAfterSentencePunctuation() {
        assertEquals("Again", EnglishHabit.apply("again", "Done. ", caps))
    }

    @Test
    fun doesNotCapitalizeMidSentence() {
        assertEquals("world", EnglishHabit.apply("world", "hello ", caps))
    }

    @Test
    fun capitalizesAfterNewline() {
        assertEquals("Next", EnglishHabit.apply("next", "first line\n", caps))
    }

    @Test
    fun capitalizesThroughClosingQuote() {
        assertEquals("Sure", EnglishHabit.apply("sure", "He said \"hi.\" ", caps))
    }

    @Test
    fun addsSpaceAfterTrailingPunctuation() {
        assertEquals("hello, ", EnglishHabit.apply("hello,", "", 0))
        assertEquals("go! ", EnglishHabit.apply("go!", "", 0))
    }

    @Test
    fun doesNotDoubleAnExistingSpace() {
        assertEquals("hello, ", EnglishHabit.apply("hello, ", "", 0))
        assertEquals("word\n", EnglishHabit.apply("word\n", "", 0))
    }

    @Test
    fun doesNotPadDecimals() {
        assertEquals("3.", EnglishHabit.apply("3.", "", 0))
        assertEquals("3.14", EnglishHabit.apply("3.14", "", 0))
    }

    @Test
    fun doesNotPadUrlFragments() {
        assertEquals("https://", EnglishHabit.apply("https://", "", 0))
    }

    @Test
    fun padsAfterAbbreviationTheSameWayAsAnySentenceEnd() {
        assertEquals("e.g. ", EnglishHabit.apply("e.g.", "", 0))
    }

    @Test
    fun relativePathsAndDottedAddressesDoNotAcquireCapitalsOrSpaces() {
        for (path in listOf("src/main.kt", "./file", "../docs/", "dir/sub/file.txt", "dir/sub/file", "www.example.com")) {
            assertEquals(path, EnglishHabit.apply(path, "", caps))
            assertEquals(":", EnglishHabit.apply(":", path, caps))
        }
        assertEquals("And/or ", EnglishHabit.apply("and/or ", "", caps))
        assertEquals("Hello, ", EnglishHabit.apply("hello,", "", caps))
    }

    @Test
    fun preservesQuotedBrandsAndNonTerminalAbbreviations() {
        assertEquals("“iPhone”", EnglishHabit.apply("“iPhone”", "", caps))
        assertEquals("(macOS)", EnglishHabit.apply("(macOS)", "Updated! ", caps))
        assertEquals("“Hello”", EnglishHabit.apply("“hello”", "", caps))
        assertEquals("examples", EnglishHabit.apply("examples", "See (e.g. ", caps))
    }

    @Test
    fun emptyTextStaysEmpty() {
        assertEquals("", EnglishHabit.apply("", "", caps))
    }

    @Test
    fun capSentencesBitMatchesTheAndroidFlag() {
        // Same bit as android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES.
        assertEquals(0x4000, EnglishHabit.CAP_SENTENCES)
    }
}
