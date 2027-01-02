// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.List;
import org.junit.Test;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

public class InkLineTouchingTest {
    private static float[][] stroke(float x, float y, float w, float h) {
        return new float[][]{{x, y}, {x + w, y + h}};
    }

    private static List<float[][]> compact() {
        return asList(stroke(0, 0, 72, 100), stroke(20, 10, 40, 60),
                stroke(65, 5, 70, 90), stroke(75, 10, 40, 70));
    }

    @Test public void compactOverlapOnlyFallsBackAfterOrdinaryCutsFail() {
        List<float[][]> ink = compact();
        assertNull(InkLineSegments.ends(ink));
        assertNull(InkLineSegments.recoverOrWideGlyph(ink));
        assertEquals(2, InkLineRepair.touchingCut(ink));
        for (float[][] stroke : ink) for (float[] point : stroke) {
            point[0] = 3 * point[0] - 100;
            point[1] = 3 * point[1] + 25;
        }
        assertEquals(2, InkLineRepair.touchingCut(ink));
    }

    @Test public void compactCanvasRequiresAFullHeightNonOverlappingSeam() {
        List<float[][]> ink = asList(stroke(0, 0, 52, 100), stroke(12, 10, 34, 60),
                stroke(60, 5, 55, 90), stroke(68, 12, 40, 68));
        assertFalse(new InkLayout.Line(ink).multiple());
        assertNull(InkLineSegments.ends(ink));
        assertEquals(2, InkLineRepair.touchingCut(ink));
        ink.set(2, stroke(50, 5, 65, 90));
        assertEquals(-1, InkLineRepair.touchingCut(ink));
        ink.set(2, stroke(60, 5, 55, 40));
        ink.set(3, stroke(68, 12, 40, 40));
        assertEquals(-1, InkLineRepair.touchingCut(ink));
        ink.set(2, stroke(60, 5, 48, 90));
        assertEquals(-1, InkLineRepair.touchingCut(ink));
    }

    @Test public void noSplitForDotNarrowRadicalOrStrokeCrossingSeam() {
        List<float[][]> ink = compact();
        ink.set(2, stroke(134, 45, 1, 2));
        ink.set(3, stroke(100, 50, 5, 4));
        assertEquals(-1, InkLineRepair.touchingCut(ink));
        ink = compact();
        ink.set(2, stroke(110, 5, 25, 90));
        ink.set(3, stroke(112, 15, 20, 65));
        assertEquals(-1, InkLineRepair.touchingCut(ink));
        ink = compact();
        ink.set(3, stroke(15, 25, 90, 70));
        assertEquals(-1, InkLineRepair.touchingCut(ink));
        ink.set(3, new float[0][]);
        assertEquals(-1, InkLineRepair.touchingCut(ink));
    }

    @Test public void twoUncertainRadicalsCannotBePromotedByDictionaryAlone() {
        List<String> left = asList("杭", "航"), right = asList("州", "洲");
        assertNull(InkLineRepair.touchingWord(left, null, right, null, (a,b) -> 3, "杭州"::equals));
        assertNull(InkLineRepair.touchingWord(left, "航", right, null, (a,b) -> 3, "杭州"::equals));
        assertEquals("杭州", InkLineRepair.touchingWord(left, "杭", right, null, (a,b) -> 2, "杭州"::equals));
        assertEquals("杭州", InkLineRepair.touchingWord(left, null, asList("州"), null, (a,b) -> 2, "杭州"::equals));
    }

    @Test public void rejectWeakMissingAndNonFiniteLinksOrWordFromRunnerUp() {
        List<String> left = asList("杭"), right = asList("州", "洲");
        for (double edge : new double[]{0, 1.99, Double.NaN, Double.POSITIVE_INFINITY})
            assertNull(InkLineRepair.touchingWord(left, null, right, null, (a,b) -> edge, "杭州"::equals));
        assertNull(InkLineRepair.touchingWord(left, null, right, null, null, "杭州"::equals));
        assertNull(InkLineRepair.touchingWord(left, null, right, null, (a,b) -> 3, "杭洲"::equals));
    }

    @Test public void touchingPairAcceptsOneCursiveGlyphOnlyWithEnoughRoom() {
        float[][] cursive = {{0,0}, {66,100}, {0,100}, {66,0}};
        float[][] right = stroke(75, 5, 80, 90);
        float[][] inner = stroke(85, 15, 45, 70);
        assertEquals(1, InkLineRepair.touchingCut(asList(cursive, right, inner)));
        assertEquals(-1, InkLineRepair.touchingCut(asList(stroke(0, 0, 66, 100), right, inner)));
        assertEquals(-1, InkLineRepair.touchingCut(asList(cursive, stroke(75, 5, 60, 90), inner)));
        assertEquals(2, InkLineRepair.touchingCut(asList(stroke(0, 0, 72, 100),
                stroke(12, 15, 45, 70), new float[][]{{85,0}, {151,100}, {85,100}, {151,0}})));
    }
}
