package org.fcitx.fcitx5.android.data.theme;
import org.junit.Test;
import static org.junit.Assert.*;

public class CharacterCoordinatorTest {
    @Test public void cancelledTranslationCannotClearNewRequestScene() {
        CharacterCoordinator c = new CharacterCoordinator();
        long oldRequest = c.open(CharacterCoordinator.Source.TOOL);
        assertTrue(c.setActivity(oldRequest, CharacterScenePolicy.Activity.TRANSLATING));
        assertTrue(c.close(oldRequest));
        long newRequest = c.open(CharacterCoordinator.Source.TOOL);
        assertTrue(c.setActivity(newRequest, CharacterScenePolicy.Activity.TRANSLATING));
        assertFalse(c.close(oldRequest));
        assertEquals(CharacterScenePolicy.Activity.TRANSLATING, c.activity());
        assertTrue(c.close(newRequest));
        assertEquals(CharacterScenePolicy.Activity.NONE, c.activity());
    }
    @Test public void toolActivityEndsOnCompletionAndCannotReviveAfterClose() {
        CharacterCoordinator c = new CharacterCoordinator();
        long input = c.open(CharacterCoordinator.Source.INPUT);
        c.markTyping(input, 100);
        long tool = c.open(CharacterCoordinator.Source.TOOL);
        assertTrue(c.setActivity(tool, CharacterScenePolicy.Activity.LISTENING));
        assertEquals(CharacterScenePolicy.Activity.LISTENING, c.activity());
        assertTrue(c.setActivity(tool, CharacterScenePolicy.Activity.NONE));
        assertEquals(CharacterScenePolicy.Activity.TYPING, c.activity());
        assertTrue(c.setActivity(tool, CharacterScenePolicy.Activity.HANDWRITING));
        assertTrue(c.close(tool));
        assertFalse(c.setActivity(tool, CharacterScenePolicy.Activity.HANDWRITING));
        assertEquals(CharacterScenePolicy.Activity.TYPING, c.activity());
    }
    @Test public void typingExpiresAfterInactivityAndLateCallbacksCannotAffectNewSessions() {
        CharacterCoordinator c = new CharacterCoordinator();
        long first = c.open(CharacterCoordinator.Source.INPUT);
        assertEquals(CharacterScenePolicy.Activity.NONE, c.activity());
        long clipboard = c.open(CharacterCoordinator.Source.CLIPBOARD);
        assertFalse(c.markTyping(clipboard, 99));
        assertTrue(c.markTyping(first, 100));
        assertEquals(CharacterScenePolicy.Activity.TYPING, c.activity());
        assertTrue(c.markTyping(first, 1000));
        assertFalse(c.expireTyping(first, 1900));
        assertTrue(c.typingRemaining(first, 1900) > 0);
        assertTrue(c.expireTyping(first, 2800));
        assertEquals(CharacterScenePolicy.Activity.NONE, c.activity());
        c.close(first);
        long next = c.open(CharacterCoordinator.Source.INPUT);
        assertTrue(c.markTyping(next, 3000));
        assertFalse(c.expireTyping(first, 10000));
        assertEquals(CharacterScenePolicy.Activity.TYPING, c.activity());
    }
    @Test public void ownersMustBeLiveAndStaleTokensCannotAffectNewSessions() {
        CharacterCoordinator c = new CharacterCoordinator();
        long old = c.open(CharacterCoordinator.Source.INPUT);
        assertTrue(c.setActivity(old, CharacterScenePolicy.Activity.TYPING));
        c.close(old);
        long current = c.open(CharacterCoordinator.Source.INPUT);
        assertFalse(c.setActivity(old, CharacterScenePolicy.Activity.LISTENING));
        assertFalse(c.close(old));
        assertEquals(CharacterScenePolicy.Activity.NONE, c.activity());
        assertTrue(c.setActivity(current, CharacterScenePolicy.Activity.TYPING));
        assertEquals(CharacterScenePolicy.Activity.TYPING, c.activity());
    }
    @Test public void directFeedbackWinsUntilExpiredAndDoesNotQueue() {
        CharacterCoordinator c = new CharacterCoordinator();
        long input = c.open(CharacterCoordinator.Source.INPUT);
        long clipboard = c.open(CharacterCoordinator.Source.CLIPBOARD);
        assertTrue(c.feedback(input, CharacterCoordinator.Feedback.WAVE, true, 100));
        assertTrue(c.ownsFeedback(input, 200));
        assertFalse(c.ownsFeedback(clipboard, 200));
        assertFalse(c.feedback(clipboard, CharacterCoordinator.Feedback.WRITE, false, 200));
        assertEquals(CharacterCoordinator.Feedback.WAVE, c.feedbackAt(200));
        assertNull(c.feedbackAt(900));
        assertFalse(c.ownsFeedback(input, 900));
        assertTrue(c.feedback(clipboard, CharacterCoordinator.Feedback.WRITE, false, 900));
        c.close(clipboard);
        assertNull(c.feedbackAt(901));
    }
    @Test public void closingNestedOwnerRestoresPreviousActivity() {
        CharacterCoordinator c = new CharacterCoordinator();
        long first = c.open(CharacterCoordinator.Source.INPUT);
        c.setActivity(first, CharacterScenePolicy.Activity.TYPING);
        long second = c.open(CharacterCoordinator.Source.CLIPBOARD);
        c.setActivity(second, CharacterScenePolicy.Activity.HANDWRITING);
        assertEquals(CharacterScenePolicy.Activity.HANDWRITING, c.activity());
        c.close(second);
        assertEquals(CharacterScenePolicy.Activity.TYPING, c.activity());
    }
    @Test public void scheduleIsIndependentAndSleepRemainsHigherPriority() {
        CharacterCoordinator c = new CharacterCoordinator();
        long input = c.open(CharacterCoordinator.Source.INPUT);
        assertTrue(c.setActivity(input, CharacterScenePolicy.Activity.TYPING));
        assertEquals(CharacterScenePolicy.Scene.SLEEP, CharacterScenePolicy.resolve(CharacterScenePolicy.Mode.AUTO,
            60, c.activity(), CharacterScenePolicy.Schedule.DEFAULT));
        assertEquals(CharacterScenePolicy.Scene.WORK, CharacterScenePolicy.resolve(CharacterScenePolicy.Mode.AUTO,
            600, c.activity(), CharacterScenePolicy.Schedule.DEFAULT));
    }
}
