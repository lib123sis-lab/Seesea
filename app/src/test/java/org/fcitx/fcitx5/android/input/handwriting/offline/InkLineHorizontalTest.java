// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.List;
import java.util.function.ToDoubleBiFunction;
import org.junit.Test;
import static java.util.Arrays.asList;
import static org.junit.Assert.*;

public class InkLineHorizontalTest {
    private static float[][] stroke(float x, float y, float width, float height) {
        return new float[][]{{x,y},{x+width,y+height}};
    }

    private final List<float[][]> ink = asList(stroke(0,0,70,100),
            stroke(95,45,60,5),stroke(166,0,70,100),stroke(166,80,70,-50));
    private final List<String> lines = asList("看错","看措");
    private final int[] cuts = {1,4};
    private final double[][] costs = {null, {0,.5}};
    private final InkLineRepair.Choices read = (part, margins, pool) ->
            part.size() == 1 ? asList("一") : asList("看");

    private List<String> reopen(ToDoubleBiFunction<String,String> support, InkLineRepair.Choices reader)
            throws Exception {
        return InkLineRepair.reopen(ink, cuts, costs, lines, reader, support, word -> false);
    }

    @Test public void detachedHorizontalNeedsFullHeightCompanionAndWhitespace() throws Exception {
        ToDoubleBiFunction<String,String> support = (a,b) -> b.equals("错") ? 0 : 2;
        assertEquals(asList("看一看","看错","看措"),reopen(support,read));
        ink.set(1,stroke(95,45,10,5));
        assertSame(lines,reopen(support,read));
        ink.set(1,stroke(95,45,74,5));
        assertSame(lines,reopen(support,read));
        ink.set(1,stroke(95,45,60,5));
        costs[1][1] = 3;
        assertSame(lines,reopen(support,read));
    }

    @Test public void rareSplitKeepsTheLeaderAndRequiresTwoClearVisualWinners() throws Exception {
        ToDoubleBiFunction<String,String> sparse = (a,b) -> b.equals("一") ? 2 : 0;
        assertEquals(asList("看错","看措","看一看"),reopen(sparse,read));
        assertSame(lines,reopen(sparse,(part,margins,pool) -> {
            margins[1] = 1;
            return part.size() == 1 ? asList("一") : asList("看","着");
        }));
        assertSame(lines,reopen((a,b) -> a.equals("一") ? Double.NaN : sparse.applyAsDouble(a,b),read));
        assertSame(lines,reopen((a,b) -> 0,read));
    }

    @Test public void compactFoldMayTouchOnlyAfterOrdinarySegmentationFails() {
        List<float[][]> line = asList(stroke(0,0,95,100),stroke(0,100,95,-100),
                stroke(120,0,95,100),stroke(120,100,95,-100),
                new float[][]{{240,0},{340,0},{240,100},{340,100}},
                new float[][]{{330,0},{430,0},{330,100}});
        assertNull(InkLineSegments.ends(line));
        assertArrayEquals(new int[]{2,4,5,6}, InkLineSegments.recover(line));
        line.set(5,stroke(330,0,100,100));
        assertNull(InkLineSegments.recover(line));
    }
}
