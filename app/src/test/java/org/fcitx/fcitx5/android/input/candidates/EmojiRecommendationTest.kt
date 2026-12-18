// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** G13 boundaries: dictionary, learning, cooldown and the "never recommend" gates. */
class EmojiRecommendationTest {

    @Before
    fun setUp() {
        EmojiRecommendation.reset()
    }

    @Test
    fun dictionaryHitIsExactWholeWord() {
        assertEquals("😄", EmojiRecommendation.recommend("开心"))
        assertEquals("😭", EmojiRecommendation.recommend("大哭"))
        assertEquals("❤️", EmojiRecommendation.recommend("爱心"))
        // Surrounding whitespace is trimmed, the word itself must match exactly.
        assertEquals("👍", EmojiRecommendation.recommend("  点赞 "))
        // Substrings and fuzzy variants never hit.
        assertNull(EmojiRecommendation.recommend("开心果"))
        assertNull(EmojiRecommendation.recommend("不高兴"))
        assertNull(EmojiRecommendation.recommend("点"))
    }

    @Test
    fun dictionaryMissReturnsNull() {
        assertNull(EmojiRecommendation.recommend("量子力学"))
        assertNull(EmojiRecommendation.recommend(""))
        assertNull(EmojiRecommendation.recommend("   "))
        assertNull(EmojiRecommendation.recommend(null))
    }

    @Test
    fun dictionaryIsLargeAndWellFormed() {
        assertTrue(
            "dictionary must stay useful: ${EmojiRecommendation.DICTIONARY.size}",
            EmojiRecommendation.DICTIONARY.size >= 40
        )
        EmojiRecommendation.DICTIONARY.forEach { (word, emoji) ->
            assertTrue("key must be 2+ chars: $word", word.length >= 2)
            assertTrue("key must be Chinese: $word", word.all { it in '\u4E00'..'\u9FFF' })
            assertTrue("value must not be blank: $word", emoji.isNotBlank())
        }
    }

    @Test
    fun passwordFieldNeverRecommends() {
        EmojiRecommendation.noteCommitted("开心", passwordField = true, nowMs = 1_000L)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_000L))
        // A real (non-password) commit in the same session still works afterwards.
        EmojiRecommendation.noteCommitted("开心", passwordField = false, nowMs = 2_000L)
        assertNotNull(EmojiRecommendation.pendingSuggestion(nowMs = 2_000L))
    }

    @Test
    fun englishAndSingleCharNeverRecommend() {
        // Pure English input, including a Latin-only word that happens to be long.
        assertNull(EmojiRecommendation.recommend("hello"))
        assertNull(EmojiRecommendation.recommend("happy"))
        EmojiRecommendation.noteCommitted("hello", nowMs = 1_000L)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_000L))
        // A single Chinese character is not a "word" for this feature.
        assertNull(EmojiRecommendation.recommend("笑"))
        EmojiRecommendation.noteCommitted("笑", nowMs = 1_000L)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_000L))
        assertFalse(EmojiRecommendation.isEligibleWord("笑"))
        assertTrue(EmojiRecommendation.isEligibleWord("开心"))
    }

    @Test
    fun existingEmojiChipOrPreeditSuppresses() {
        EmojiRecommendation.noteCommitted("开心", nowMs = 1_000L)
        assertNotNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_000L))
        // An emoji chip from another source is already on the strip.
        assertFalse(EmojiRecommendation.shouldShow(true, englishMode = false, preedit = ""))
        // English layout, or a live composition: the Chinese commit is not the current frame.
        assertFalse(EmojiRecommendation.shouldShow(false, englishMode = true, preedit = ""))
        assertFalse(EmojiRecommendation.shouldShow(false, englishMode = false, preedit = "kai"))
        assertTrue(EmojiRecommendation.shouldShow(false, englishMode = false, preedit = ""))
    }

    @Test
    fun sameWordIsNotRepeatedWithinThreeSeconds() {
        EmojiRecommendation.noteCommitted("开心", nowMs = 10_000L)
        val first = EmojiRecommendation.pendingSuggestion(nowMs = 10_000L)
        assertNotNull(first)
        EmojiRecommendation.markShown(nowMs = 10_000L)
        EmojiRecommendation.consumePending()

        // Re-committing the same word one second later must not flash the chip again.
        EmojiRecommendation.noteCommitted("开心", nowMs = 11_000L)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 11_000L))
        EmojiRecommendation.noteCommitted("开心", nowMs = 12_999L)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 12_999L))

        // After the cooldown the same word is allowed again.
        EmojiRecommendation.noteCommitted("开心", nowMs = 13_000L)
        assertNotNull(EmojiRecommendation.pendingSuggestion(nowMs = 13_000L))
    }

    @Test
    fun pendingOfferExpiresWhenNeverShown() {
        EmojiRecommendation.noteCommitted("开心", nowMs = 1_000L)
        assertNotNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_000L))
        assertNull(
            EmojiRecommendation.pendingSuggestion(
                nowMs = 1_000L + EmojiRecommendation.VISIBLE_MS + 1
            )
        )
    }

    @Test
    fun learningOnlyFillsWordsOutsideTheDictionary() {
        // 呵呵 is not in the built-in dictionary: a hand-picked emoji teaches the association.
        assertNull(EmojiRecommendation.recommend("呵呵"))
        EmojiRecommendation.noteCommitted("呵呵", nowMs = 1_000L)
        EmojiRecommendation.markShown(nowMs = 1_000L)
        assertTrue(EmojiRecommendation.noteEmojiPicked("😏", nowMs = 1_001L))
        assertEquals("😏", EmojiRecommendation.recommend("呵呵"))
        assertEquals(1, EmojiRecommendation.learnedCount("呵呵", "😏"))
        // Repeated picks raise the count, and the most-picked glyph wins.
        EmojiRecommendation.noteEmojiPicked("😏", nowMs = 1_002L)
        assertEquals(2, EmojiRecommendation.learnedCount("呵呵", "😏"))
        EmojiRecommendation.recordUsage("呵呵", "🙃")
        assertEquals("😏", EmojiRecommendation.recommend("呵呵"))
        EmojiRecommendation.recordUsage("呵呵", "🙃")
        // Tie keeps the earlier, higher-confidence insertion instead of flickering.
        assertEquals("😏", EmojiRecommendation.recommend("呵呵"))

        // The dictionary always outranks learning, even with a heavy manual count.
        repeat(9) { EmojiRecommendation.recordUsage("开心", "😡") }
        assertEquals("😄", EmojiRecommendation.recommend("开心"))
    }

    @Test
    fun switchOffSuppressesEverything() {
        EmojiRecommendation.noteCommitted("开心", enabled = false, nowMs = 1_000L)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_000L))
        EmojiRecommendation.noteCommitted("开心", enabled = true, nowMs = 2_000L)
        assertNotNull(EmojiRecommendation.pendingSuggestion(nowMs = 2_000L))
    }

    @Test
    fun tapConsumesTheOfferExactlyOnce() {
        EmojiRecommendation.noteCommitted("吃饭", nowMs = 1_000L)
        assertEquals("🍚", EmojiRecommendation.consumePending()?.emoji)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_000L))
        assertNull(EmojiRecommendation.consumePending())
    }

    @Test
    fun ineligibleWordClearsPreviousOffer() {
        EmojiRecommendation.noteCommitted("开心", nowMs = 1_000L)
        assertNotNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_000L))
        // Committing punctuation replaces the pending offer: a stale word must not linger.
        EmojiRecommendation.noteCommitted("。", nowMs = 1_100L)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_100L))
    }

    @Test
    fun disablingOrPasswordCommitCannotLearnPreviousWord() {
        EmojiRecommendation.noteCommitted("呵呵", nowMs = 1_000L)
        EmojiRecommendation.noteCommitted("开心", enabled = false, nowMs = 1_001L)
        assertFalse(EmojiRecommendation.noteEmojiPicked("😏", nowMs = 1_002L))
        assertEquals(0, EmojiRecommendation.learnedCount("呵呵", "😏"))

        EmojiRecommendation.noteCommitted("呵呵", nowMs = 2_000L)
        EmojiRecommendation.noteCommitted("开心", passwordField = true, nowMs = 2_001L)
        assertFalse(EmojiRecommendation.noteEmojiPicked("😏", nowMs = 2_002L))
    }

    @Test
    fun offerExpiresAtDeadline() {
        EmojiRecommendation.noteCommitted("开心", nowMs = 1_000L)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_000L + EmojiRecommendation.VISIBLE_MS))
    }

    @Test
    fun learningRequiresSameSessionAndCursorAndExpires() {
        EmojiRecommendation.noteCommitted("呵呵", nowMs = 1_000L, owner = 1L, movement = 2L)
        assertFalse(EmojiRecommendation.noteEmojiPicked("😏", owner = 2L, movement = 2L, nowMs = 1_001L))
        EmojiRecommendation.noteCommitted("呵呵", nowMs = 2_000L, owner = 1L, movement = 2L)
        assertFalse(EmojiRecommendation.noteEmojiPicked("😏", owner = 1L, movement = 3L, nowMs = 2_001L))
        EmojiRecommendation.noteCommitted("呵呵", nowMs = 3_000L, owner = 1L, movement = 2L)
        assertFalse(EmojiRecommendation.noteEmojiPicked("😏", owner = 1L, movement = 2L, nowMs = 11_000L))
        assertEquals(0, EmojiRecommendation.learnedCount("呵呵", "😏"))
    }

    @Test
    fun noLearningStillOffersBuiltInButNeverLearnsOrUsesLearned() {
        EmojiRecommendation.recordUsage("呵呵", "😏")
        EmojiRecommendation.noteCommitted("呵呵", nowMs = 1_000L, allowsLearning = false)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_001L))
        assertFalse(EmojiRecommendation.noteEmojiPicked("🙃", nowMs = 1_001L, allowsLearning = false))
        EmojiRecommendation.noteCommitted("开心", nowMs = 2_000L, allowsLearning = false)
        assertEquals("😄", EmojiRecommendation.pendingSuggestion(nowMs = 2_001L)?.emoji)
    }

    @Test
    fun sessionEndClearsTransientOfferAndLearningWord() {
        EmojiRecommendation.noteCommitted("开心", nowMs = 1_000L)
        EmojiRecommendation.endSession()
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 1_001L))
        assertFalse(EmojiRecommendation.noteEmojiPicked("😏", nowMs = 1_001L))
    }

    @Test
    fun remainingTimeIsBoundToCommitOwnerAndCursor() {
        EmojiRecommendation.noteCommitted("开心", nowMs = 1_000L, owner = 2L, movement = 3L)
        assertEquals(7_999L, EmojiRecommendation.remainingMs(2L, 3L, 1_001L))
        assertNull(EmojiRecommendation.remainingMs(3L, 3L, 1_001L))
        assertNull(EmojiRecommendation.remainingMs(2L, 4L, 1_001L))
        assertNull(EmojiRecommendation.remainingMs(2L, 3L, 9_000L))
    }

    @Test
    fun replacingConnectionCannotShowOrLearnPreviousEditorState() {
        val old = Any()
        val replacement = Any()
        EmojiRecommendation.noteCommitted("开心", nowMs = 1_000L, owner = 1L, connection = old)
        assertNull(EmojiRecommendation.remainingMs(1L, 0L, 1_001L, replacement))
        assertFalse(EmojiRecommendation.noteEmojiPicked("😏", owner = 1L, nowMs = 1_001L, connection = replacement))
        assertNotNull(EmojiRecommendation.remainingMs(1L, 0L, 1_001L, old))
    }

    @Test
    fun newCompositionClearsOfferButPreservesSameEditorCooldown() {
        EmojiRecommendation.noteCommitted("开心", nowMs = 1_000L)
        EmojiRecommendation.markShown(nowMs = 1_000L)
        EmojiRecommendation.clearPending()
        EmojiRecommendation.noteCommitted("开心", nowMs = 2_000L)
        assertNull(EmojiRecommendation.pendingSuggestion(nowMs = 2_000L))
        EmojiRecommendation.noteCommitted("开心", nowMs = 4_000L)
        assertNotNull(EmojiRecommendation.pendingSuggestion(nowMs = 4_000L))
    }
}
