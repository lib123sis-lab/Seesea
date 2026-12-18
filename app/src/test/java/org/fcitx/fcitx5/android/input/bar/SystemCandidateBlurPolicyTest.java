// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar;

import org.junit.Test;
import static org.junit.Assert.*;

public class SystemCandidateBlurPolicyTest {
    @Test public void requiresEveryRuntimeCondition() {
        assertTrue(SystemCandidateBlurPolicy.allowed(31, true, true, true, true, true, true, false, false, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(30, true, true, true, true, true, true, false, false, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, false, true, true, true, true, true, false, false, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, false, true, true, true, true, false, false, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, true, false, true, true, true, false, false, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, true, true, false, true, true, false, false, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, true, true, true, false, true, false, false, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, true, true, true, true, false, false, false, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, true, true, true, true, true, true, false, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, true, true, true, true, true, false, true, true, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, true, true, true, true, true, false, false, false, true, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, true, true, true, true, true, false, false, true, false, true));
        assertFalse(SystemCandidateBlurPolicy.allowed(31, true, true, true, true, true, true, false, false, true, true, false));
    }
    @Test public void failureWaitsForRetryDeadline() {
        assertFalse(SystemCandidateBlurPolicy.retryDue(4_999L, 5_000L));
        assertTrue(SystemCandidateBlurPolicy.retryDue(5_000L, 5_000L));
        assertTrue(SystemCandidateBlurPolicy.retryDue(1L, 0L));
    }
    @Test public void acceptsOnlyACompletePositiveRectInsideImeWindow() {
        assertTrue(SystemCandidateBlurPolicy.inside(1000, 800, 20, 40, 400, 48));
        assertTrue(SystemCandidateBlurPolicy.inside(1000, 800, 600, 752, 400, 48));
        assertFalse(SystemCandidateBlurPolicy.inside(0, 800, 0, 0, 100, 48));
        assertFalse(SystemCandidateBlurPolicy.inside(1000, 800, -1, 0, 100, 48));
        assertFalse(SystemCandidateBlurPolicy.inside(1000, 800, 900, 0, 101, 48));
        assertFalse(SystemCandidateBlurPolicy.inside(1000, 800, 0, 0, 0, 48));
        assertFalse(SystemCandidateBlurPolicy.inside(1000, 800, Integer.MAX_VALUE, 0, 200, 48));
    }
}
