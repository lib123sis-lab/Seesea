// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class InkLineRecoveryTest {
    private static List<float[][]> pair(float gap, float height) {
        List<float[][]> ink = new ArrayList<>();
        ink.add(new float[][]{{0, 0}, {70, 100}});
        ink.add(new float[][]{{0, 80}, {70, 40}});
        ink.add(new float[][]{{70 + gap, 10}, {130 + gap, 10 + height}});
        return ink;
    }

    @Test public void compactPairWithOneStrokeNeedsWhitespaceAndFullHeight() {
        List<float[][]> ink = pair(15, 70);
        assertNull(InkLineSegments.ends(ink));
        assertArrayEquals(new int[]{2, 3}, InkLineSegments.recover(ink));
        assertNull(InkLineSegments.recover(pair(15, 15)));
        assertNull(InkLineSegments.recover(pair(2, 70)));
    }

    private static List<float[][]> withEnding(float width) {
        List<float[][]> ink = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            int x = 120 * i;
            ink.add(new float[][]{{x, 0}, {x + 80, 100}});
            ink.add(new float[][]{{x + 10, 80}, {x + 75, 45}});
        }
        ink.add(new float[][]{{390, 30}, {390 + width, 33}});
        return ink;
    }

    @Test public void longLineCanEndWithHorizontalButNotTinyMark() {
        List<float[][]> ink = withEnding(70);
        assertNull(InkLineSegments.ends(ink));
        assertArrayEquals(new int[]{2, 4, 6, 7}, InkLineSegments.recover(ink));
        assertNull(InkLineSegments.recover(withEnding(8)));
    }

    @Test public void threeGlyphFallbackHandlesDetachedHorizontalButNotShortDot() {
        List<float[][]> ink = new ArrayList<>();
        for (int x : new int[]{0,205}) {
            ink.add(new float[][]{{x, 0}, {x + 70, 100}});
            ink.add(new float[][]{{x + 10, 80}, {x + 65, 45}});
            ink.add(new float[][]{{x + 10, 10}, {x + 50, 80}});
        }
        ink.add(3, new float[][]{{87, 45}, {188, 48}});
        assertNull(InkLineSegments.ends(ink));
        assertArrayEquals(new int[]{3, 4, 7}, InkLineSegments.recover(ink));
        ink.get(3)[1][0] = 99;
        assertNull(InkLineSegments.recover(ink));
    }

    @Test public void refusesUnsupportedGeometryAndOversizedJobs() {
        List<float[][]> ink = pair(15, 70);
        ink.set(0, new float[0][]);
        assertNull(InkLineSegments.recover(ink));
        ink.clear();
        for (int i = 0; i < 97; i++) ink.add(new float[][]{{0, 0}, {140, 100}});
        assertNull(InkLineSegments.recover(ink));
    }

    private static List<float[][]> touching(float start, float height) {
        List<float[][]> ink = new ArrayList<>();
        ink.add(new float[][]{{0, 0}, {94, 0}, {0, 100}, {94, 100}});
        ink.add(new float[][]{{20, 35}, {82, 88}, {20, 88}, {36, 100}});
        ink.add(new float[][]{{start, 0}, {166, 0}, {start, height}, {166, height}});
        return ink;
    }

    @Test public void compactRecoveryAcceptsTwoOverlappingFullGlyphsOnlyAsFallback() {
        List<float[][]> ink = touching(76, 90);
        assertNull(InkLineSegments.ends(ink));
        assertArrayEquals(new int[]{2, 3}, InkLineSegments.recover(ink));
    }

    @Test public void compactRecoveryRejectsSmallMarksAndStrongOverlap() {
        assertNull(InkLineSegments.recover(touching(76, 34)));
        assertNull(InkLineSegments.recover(touching(50, 92)));
        List<float[][]> simple = touching(76, 90);
        simple.set(2, new float[][]{{76, 0}, {166, 90}});
        assertNull(InkLineSegments.recover(simple));
    }

    @Test public void rejectsLargeSparseComponentAndDoesNotCountPenUpTravel() {
        List<float[][]> ink = touching(76, 90);
        ink.set(1, new float[][]{{0, 0}, {80, 80}});
        assertNull(InkLineSegments.recover(ink));
    }

    @Test public void rejectsLopsidedInkEvenWhenBothComponentsAreComplex() {
        List<float[][]> ink = touching(76, 90);
        ink.set(1, new float[][]{{0, 0}, {80, 90}, {0, 80}, {90, 0}, {0, 0}});
        assertNull(InkLineSegments.recover(ink));
    }

    @Test public void acceptsBalancedTouchingPairWithSingleStrokeOnLeft() {
        List<float[][]> ink = touching(76, 90);
        java.util.Collections.reverse(ink);
        for (float[][] stroke : ink) for (float[] point : stroke) point[0] = 166 - point[0];
        assertArrayEquals(new int[]{1, 3}, InkLineSegments.recover(ink));
    }
}
