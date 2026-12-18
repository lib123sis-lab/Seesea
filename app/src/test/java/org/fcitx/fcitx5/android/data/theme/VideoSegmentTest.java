// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

import org.junit.Test;
import static org.junit.Assert.*;

public class VideoSegmentTest {
    @Test public void fullClipIsNotTrimmedByDefault() {
        VideoSegment clip = new VideoSegment(0, 0, 150000);
        assertTrue(clip.full);
        assertEquals(0, clip.start);
        assertEquals(150000, clip.end);
    }
    @Test public void startOnlyAndEndOnlyAreValid() {
        VideoSegment clip = new VideoSegment(1200, 0, 2400);
        assertFalse(clip.full);
        assertEquals(2400, clip.end);
        assertEquals(1200, clip.start);
        assertEquals(678, new VideoSegment(0, 678, 2400).end);
    }
    @Test public void customSegmentCanBeChangedRepeatedly() {
        VideoSegment clip = new VideoSegment(100, 890, 2000);
        assertEquals(100, clip.start);
        assertEquals(890, clip.end);
        assertFalse(clip.full);
        assertTrue(new VideoSegment(0, 2000, 2000).full);
    }
    @Test public void invalidDurationsOrEndpointsDoNotCauseSeekLoops() {
        assertTrue(new VideoSegment(0, 0, 66).full);
        assertTrue(new VideoSegment(5000, 2000, 4000).full);
        assertTrue(new VideoSegment(1800, 1920, 4000).full);
        assertTrue(new VideoSegment(Long.MAX_VALUE, 0, 1200).full);
        assertThrows(IllegalArgumentException.class, () -> new VideoSegment(0, 0, 0));
    }
}
