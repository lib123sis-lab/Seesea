// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class InkLineRepairTest {
    private static void mark(List<float[][]> ink, int x, int width, int height) {
        ink.add(new float[][]{{x, 0}, {x + width, height}});
    }
    private static List<float[][]> trace() {
        List<float[][]> ink = new ArrayList<>();
        for (int x : new int[]{0, 120, 240}) mark(ink, x, 80, 100);
        for (int x : new int[]{360, 425}) {
            mark(ink, x, 65, 90);
            mark(ink, x, 60, 90);
            mark(ink, x, 65, 90);
        }
        return ink;
    }
    private final List<String> lines = asList("𠀀乙丙中", "甲乙丙中", "甲乙丙申", "甲丁丙中", "甲乙丁中");
    private final int[] ends = {1, 2, 3, 9};
    private final double[][] costs = {null, null, null, {0, .4}};

    @Test public void onlyOneExtraCutPreservesExistingOrderAndFullCodePoints() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<String> result = InkLineRepair.add(trace(), ends, costs, lines, strokes -> {
            assertEquals(3, strokes.size());
            return calls.getAndIncrement() == 0 ? "丁" : "戊";
        });
        assertEquals(2, calls.get());
        assertEquals("𠀀乙丙丁戊", result.remove(1));
        assertEquals(lines, result);
    }

    @Test public void eitherUncertainHalfRejectsWithoutDroppingTheLine() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        assertSame(lines, InkLineRepair.add(trace(), ends, costs, lines,
                strokes -> calls.incrementAndGet() == 1 ? "丁" : null));
        assertEquals(2, calls.get());
        assertSame(lines, InkLineRepair.add(trace(), ends, costs, lines,
                strokes -> { calls.incrementAndGet(); return null; }));
        assertEquals(3, calls.get());
    }

    @Test public void uncertainDetachedStrokeCanRejoinOnlyItsNeighbour() throws Exception {
        List<float[][]> ink = trace().subList(1, 7);
        ink.set(5, new float[][]{{425, 0}, {475, 85}});
        List<String> result = InkLineRepair.add(ink, new int[]{1,2,5,6},
                new double[][]{null,null,{0,.6},{0,1.5}}, lines, strokes -> {
                    assertEquals(4, strokes.size());
                    return "明";
                });
        assertEquals("𠀀乙明", result.get(1));
        assertEquals(lines.get(0), result.get(0));
    }

    @Test public void shortOrConfirmedLinesRequireNoExtraInference() throws Exception {
        InkLineRepair.Predictor mustNotRun = s -> { throw new AssertionError(); };
        assertSame(lines, InkLineRepair.add(trace(), ends, new double[][]{null,null,null,{0,2}}, lines, mustNotRun));
        assertSame(lines, InkLineRepair.add(trace(), ends, new double[4][], lines, mustNotRun));
        assertSame(lines, InkLineRepair.add(trace(), new int[]{2,3,9}, costs, lines, mustNotRun));
    }

    private List<String> split(double[][] margins, double oldLink, double newLink) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        return InkLineRepair.add(trace(), ends, margins, lines,
                s -> calls.getAndIncrement() == 0 ? "丁" : "戊",
                (a, b) -> b.equals("中") ? oldLink : b.equals("丁") ? newLink : 2.0);
    }

    @Test public void splitNeedsTwoConfirmedGlyphsAndAllLinksBeforeTakingFirst() throws Exception {
        List<String> result = split(costs, 0, 2);
        assertEquals("𠀀乙丙丁戊", result.get(0));
        assertEquals(lines, result.subList(1, result.size()));
        assertEquals(lines.get(0), split(costs, .001, 2).get(0));
        assertEquals(lines.get(0), split(costs, 0, .2).get(0));
        assertEquals(lines.get(0), split(costs, 0, Double.NaN).get(0));
        double[][] unclear = {null, {0, .8}, null, {0, .4}};
        assertEquals(lines.get(0), split(unclear, 0, 2).get(0));
    }

    @Test public void splitInsideLineChecksBothOriginalNeighbours() throws Exception {
        List<float[][]> ink = new ArrayList<>(trace());
        ink.add(ink.remove(0));
        ink.set(8, new float[][]{{530, 0}, {610, 100}});
        for (String keep : new String[]{"乙丙", "丙中", ""}) {
            AtomicInteger calls = new AtomicInteger();
            List<String> result = InkLineRepair.add(ink, new int[]{1, 2, 8, 9},
                    new double[][]{null, null, {0, .6}, null}, lines,
                    s -> calls.getAndIncrement() == 0 ? "丁" : "戊",
                    (a,b) -> (a+b).equals(keep) ? .01 : a.equals("丙") || b.equals("丙") ? 0 : 2);
            assertEquals(2, calls.get());
            assertEquals(keep.isEmpty() ? "𠀀乙丁戊中" : lines.get(0), result.get(0));
        }
    }
}
