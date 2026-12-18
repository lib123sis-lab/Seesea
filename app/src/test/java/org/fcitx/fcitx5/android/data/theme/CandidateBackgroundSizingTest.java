// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

import org.junit.Test;
import static org.junit.Assert.*;

public class CandidateBackgroundSizingTest {
    @Test public void boundsBothOrientationsWithoutUpscaling() {
        assertEquals(1, CandidateBackgroundSizing.sampleSize(2048, 500));
        assertEquals(2, CandidateBackgroundSizing.sampleSize(4096, 500));
        assertEquals(8, CandidateBackgroundSizing.sampleSize(500, 9000));
        assertTrue(Integer.MAX_VALUE / CandidateBackgroundSizing.sampleSize(Integer.MAX_VALUE, 1) <= 2048);
    }
    @Test(expected = IllegalArgumentException.class) public void rejectsEmptyImages() {
        CandidateBackgroundSizing.sampleSize(0, 10);
    }
}
