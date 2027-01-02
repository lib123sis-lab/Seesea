// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.Arrays;
import java.util.List;
import java.util.function.ToDoubleBiFunction;
import org.junit.Test;

import static org.junit.Assert.*;

public class InkLineCursiveTest {
    private static float[][] connected(float x) {
        return new float[][]{{x,0}, {x + 100,0}, {x,100}, {x + 100,100}};
    }

    private static List<float[][]> line(float lastX) {
        return Arrays.asList(new float[][]{{0,0},{95,100}}, new float[][]{{0,100},{95,0}},
                new float[][]{{120,0},{215,100}}, new float[][]{{120,100},{215,0}},
                connected(240), connected(lastX));
    }

    @Test public void overlappingConnectedStrokesRecoverOnlyOnRetry() {
        List<float[][]> strokes = line(330);
        assertNull(InkLineSegments.ends(strokes));
        assertArrayEquals(new int[]{2,4,5,6}, InkLineSegments.recover(strokes));
        assertArrayEquals(new int[]{2,4,5,6}, InkLineSegments.recoverOrWideGlyph(strokes));
        for (float[][] stroke : strokes) for (float[] p : stroke) {
            p[0] = p[0] * 2 + 10;
            p[1] = p[1] * 2 - 5;
        }
        assertArrayEquals(new int[]{2,4,5,6}, InkLineSegments.recover(strokes));
    }

    @Test public void simpleSweepOrDeepOverlapDoesNotQualify() {
        List<float[][]> strokes = line(330);
        strokes.set(5, new float[][]{{330,0},{430,100}});
        assertNull(InkLineSegments.recover(strokes));
        assertNull(InkLineSegments.recover(line(321)));
        assertArrayEquals(new int[]{2,4,5,6}, InkLineSegments.ends(line(360)));
    }

    private static final List<String> LEFT = Arrays.asList("海", "每");
    private static final List<String> RIGHT = Arrays.asList("边", "近", "过");
    private static final ToDoubleBiFunction<String,String> LINKS =
            (a,b) -> (a+b).equals("海边") ? 2.5 : 0;

    @Test public void jointEvidenceRequiresOneAnchorAndTwoUntiedWinners() {
        assertEquals("海边", InkLineRepair.exclusivePair(LEFT, 1.5, RIGHT, .5, LINKS, "海边"::equals));
        assertEquals("海边", InkLineRepair.exclusivePair(LEFT, .5, RIGHT, 1.5, LINKS, "海边"::equals));
        for (double[] gaps : new double[][]{{1,1}, {1.5,.4}, {.1,3}, {Double.NaN,2}, {1,Double.POSITIVE_INFINITY}})
            assertNull(InkLineRepair.exclusivePair(LEFT, gaps[0], RIGHT, gaps[1], LINKS, "海边"::equals));
    }

    @Test public void sparseLinkOrDictionaryCompetitorVetoesThePair() {
        for (double rival : new double[]{.001, 1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertNull(InkLineRepair.exclusivePair(LEFT, 2, RIGHT, 1,
                    (a,b) -> (a+b).equals("每过") ? rival : LINKS.applyAsDouble(a,b), "海边"::equals));
        }
        assertNull(InkLineRepair.exclusivePair(LEFT, 2, RIGHT, 1, LINKS, s -> true));
        assertNull(InkLineRepair.exclusivePair(LEFT, 2, RIGHT, 1, LINKS, "海近"::equals));
        assertNull(InkLineRepair.exclusivePair(LEFT, 2, RIGHT, 1, null, "海边"::equals));
        assertNull(InkLineRepair.exclusivePair(LEFT, 2, RIGHT, 1, (a,b) -> 0, "海边"::equals));
    }

    @Test public void crossingStrokesKeepTheDenseReferencePlaneTotals() {
        List<float[][]> shape = Arrays.asList(new float[][]{{0,0},{16,16},{0,16},{16,0}},
                new float[][]{{8,0},{8,16}});
        float[] image = new InkPlanes(shape).image();
        assertEquals(9 * 4096, image.length);
        double[] expected = {434.82949, 63.97284, 103.36297, 64.93485, 101.67891,
                64.15601, 97.02604, 74.18373, 95.74099};
        for (int plane = 0; plane < expected.length; plane++) {
            double sum = 0;
            for (int i = 0; i < 4096; i++) sum += image[plane * 4096 + i];
            assertEquals(expected[plane], sum, .0001);
        }
    }
}
