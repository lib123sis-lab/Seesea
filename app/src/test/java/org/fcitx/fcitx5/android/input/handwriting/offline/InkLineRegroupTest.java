// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class InkLineRegroupTest {
    private static List<float[][]> line(int count) {
        List<float[][]> ink = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int x = i * 105;
            ink.add(new float[][]{{x + 70, 0}, {x + 70, 100}});
            ink.add(new float[][]{{x, 10}, {x, 80}});
            ink.add(new float[][]{{x, 50}, {x + 70, 55}});
        }
        return ink;
    }

    @Test public void returnsLateMarkToEarlierCharacterWithoutChangingPenOrder() {
        List<float[][]> ink = line(4);
        float[][] mark = {{119, 18}, {125, 22}};
        ink.add(mark);
        List<float[][]> snapshot = new ArrayList<>(ink);
        assertNull(InkLineSegments.ends(ink));
        InkLineSegments.Regrouped corrected = InkLineSegments.regroup(ink, null);
        assertNotNull(corrected);
        assertArrayEquals(new int[]{3, 7, 10, 13}, corrected.ends);
        assertSame(mark, corrected.ink.get(6));
        assertEquals(snapshot, ink);
        snapshot.remove(mark);
        snapshot.add(6, mark);
        assertEquals(snapshot, corrected.ink);
    }

    @Test public void wholeGroupsOutOfOrderKeepTheirInternalOrder() {
        List<float[][]> ink = line(4);
        List<float[][]> reordered = new ArrayList<>(ink);
        Collections.rotate(reordered.subList(0, 6), 3);
        InkLineSegments.Regrouped corrected = InkLineSegments.regroup(reordered, new int[]{6, 9, 12});
        assertNotNull(corrected);
        assertEquals(ink, corrected.ink);
        assertArrayEquals(new int[]{3, 6, 9, 12}, corrected.ends);
    }

    @Test public void shortStraightAndOverlongLinesAreUntouched() {
        assertNull(InkLineSegments.regroup(line(6), null));
        for (int n : new int[]{1, 2, 3, 7, 33}) {
            List<float[][]> ink = line(n);
            Collections.rotate(ink, 3);
            assertNull(InkLineSegments.regroup(ink, null));
        }
        assertNull(InkLineSegments.regroup(line(4), new int[]{6, 12}));
    }
}
