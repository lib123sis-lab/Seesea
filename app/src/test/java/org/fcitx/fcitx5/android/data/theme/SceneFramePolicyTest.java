// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

import org.junit.Test;
import static org.junit.Assert.*;

public class SceneFramePolicyTest {
    @Test public void driftStaysInsideCropAndLoopsWithoutJump() {
        for (int ms = 0; ms < 16000; ms += 66) {
            org.junit.Assert.assertTrue(Math.abs(SceneFramePolicy.photoOffset(ms)) < .02f);
        }
        org.junit.Assert.assertEquals(0f, SceneFramePolicy.photoOffset(16000), .0001f);
        org.junit.Assert.assertTrue(SceneFramePolicy.photoOffset(4000) > .01f);
        org.junit.Assert.assertTrue(SceneFramePolicy.photoOffset(12000) < -.01f);
    }

    @Test public void onlyThrottleValidLowCapacityWhileDischarging() {
        assertTrue(SceneFramePolicy.lowBattery(0, false));
        assertTrue(SceneFramePolicy.lowBattery(15, false));
        assertFalse(SceneFramePolicy.lowBattery(16, false));
        assertFalse(SceneFramePolicy.lowBattery(8, true));
        assertFalse(SceneFramePolicy.lowBattery(Integer.MIN_VALUE, false));
        assertFalse(SceneFramePolicy.lowBattery(255, false));
    }

    @Test public void microphoneAnimationUsesTheSameConstrainedBudget() {
        assertEquals(33L, SceneFramePolicy.waveformIntervalMs(false));
        assertEquals(SceneFramePolicy.intervalMs(true, true), SceneFramePolicy.waveformIntervalMs(true));
    }

    @Test public void typingRedrawsDoNotMoveTheSceneBeforeItsNextFrame() {
        assertTrue(SceneFramePolicy.due(0, 100, 42));
        assertFalse(SceneFramePolicy.due(100, 141, 42));
        assertTrue(SceneFramePolicy.due(100, 142, 42));
        assertFalse(SceneFramePolicy.due(100, 142, 84));
        assertFalse(SceneFramePolicy.due(0, 142, 0));
    }

    @Test public void rapidTypingYieldsThenRestoresTheDecorativeBudget() {
        SceneFramePolicy.TypingBudget typing = new SceneFramePolicy.TypingBudget();
        typing.tap(1);
        typing.tap(700);
        typing.tap(820);
        typing.tap(940);
        assertEquals(42L, typing.interval(42, 941));
        typing.tap(1060);
        assertEquals(84L, typing.interval(42, 1061));
        assertEquals(0L, typing.interval(0, 1061));
        assertEquals(100L, typing.interval(100, 1061));
        assertEquals(42L, typing.interval(42, 1560));
        typing.tap(1200);
        typing.reset();
        assertEquals(42L, typing.interval(42, 1201));
    }

    @Test public void glassKeepsInputResponsiveWithoutChangingIdlePlayback() {
        SceneFramePolicy.TypingBudget budget = new SceneFramePolicy.TypingBudget();
        budget.tap(0);
        assertEquals(42L, budget.interval(42, 10, true));
        budget.tap(80);
        assertEquals(125L, budget.interval(42, 90, true));
        assertEquals(42L, budget.interval(42, 90, false));
        assertEquals(0L, budget.interval(0, 90, true));
        assertEquals(42L, budget.interval(42, 580, true));
    }

    @Test public void reducedMotionWinsEvenUnderLoad() {
        assertEquals(0L, SceneFramePolicy.intervalMs(false, false));
        assertEquals(0L, SceneFramePolicy.intervalMs(false, true));
        assertEquals(42L, SceneFramePolicy.intervalMs(true, false));
        assertEquals(84L, SceneFramePolicy.intervalMs(true, true));
    }
}
