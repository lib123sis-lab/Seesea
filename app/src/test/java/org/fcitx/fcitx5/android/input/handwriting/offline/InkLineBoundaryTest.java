// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import org.junit.Test;
import java.util.*;
import java.util.function.ToDoubleBiFunction;
import static java.util.Arrays.asList;
import static org.junit.Assert.*;

public class InkLineBoundaryTest {
    private static final ToDoubleBiFunction<String, String> LINKS =
            (a,b) -> a.equals("错") || b.equals("错") ? 0 : 2;
    private static final InkLineContext.Pool[] POOLS = new InkLineContext.Pool[3];

    @Test public void twoWeakGlyphsCanAgreeButNeverPromoteManualOnlyChoices() {
        List<String> lines = asList("去错错","去杭错","去杭州","去错州","去湖州");
        List<List<String>> choices = asList(asList("去"), asList("错","杭","湖"), asList("错","州"));
        double[][] costs = {null,{0,.5,.6},{0,.8}};
        assertEquals(asList("去杭州","去错错","去杭错","去错州","去湖州"),
                InkLinePreference.supported(lines, choices, costs, POOLS, LINKS, "杭州"::equals));
        assertSame(lines, InkLinePreference.supported(lines, choices, costs, POOLS, LINKS,
                w -> w.equals("杭州") || w.equals("湖州")));
        assertSame(lines, InkLinePreference.supported(lines, choices, costs, POOLS, (a,b) -> .001, "杭州"::equals));
        assertSame(lines, InkLinePreference.supported(lines, choices, costs, POOLS, LINKS, "去错错"::equals));
        assertSame(lines, InkLinePreference.supported(lines, choices, costs, POOLS, null, w -> false));
        List<String> manual = asList("去错错","去杭错","去错州","甲乙丙","去错京","去杭州");
        assertSame(manual, InkLinePreference.supported(manual, choices, costs, POOLS, LINKS, "杭州"::equals));
        costs[1] = null;
        assertSame(lines, InkLinePreference.supported(lines, choices, costs, POOLS, LINKS, "杭州"::equals));
    }

    private static float[][] stroke(float x, float width) {
        return new float[][]{{x,0},{x+width,100}};
    }

    @Test public void revisitAJoinedGlyphAtTheEndOnlyOnce() throws Exception {
        List<float[][]> ink = asList(stroke(0,70),stroke(100,65),stroke(180,60));
        List<String> lines = asList("去错","去措");
        int[] calls = {0};
        InkLineRepair.Choices predict = (part, costs, reserve) -> {
            calls[0]++;
            assertEquals(1,part.size());
            return part.get(0) == ink.get(1) ? asList("杭") : asList("州");
        };
        double[][] margins = {null,{0,.2}};
        List<String> out = InkLineRepair.reopen(ink,new int[]{1,3},margins,lines,predict,LINKS,"杭州"::equals);
        assertEquals(asList("去杭州","去错","去措"),out);
        assertEquals(2,calls[0]);
        assertSame(lines, InkLineRepair.reopen(ink,new int[]{1,3},margins,lines,predict,(a,b)->2,w->false));
        assertSame(lines, InkLineRepair.reopen(ink,new int[]{1,3},margins,lines,predict,LINKS,"去错"::equals));
        assertSame(lines, InkLineRepair.reopen(ink,new int[]{1,3},margins,lines,predict,null,w->false));
        assertEquals(2,calls[0]);
    }

    @Test public void noRightInferenceIfLeftContextAlreadyRejectsEveryChoice() throws Exception {
        List<float[][]> ink = asList(stroke(0,70), stroke(100,65), stroke(180,60));
        List<String> lines = asList("去错","去措");
        int[] calls = {0};
        InkLineRepair.Choices predict = (part, costs, reserve) -> {
            calls[0]++;
            return asList("杭","航");
        };
        double[][] margins = {null,{0,.2}};
        assertSame(lines, InkLineRepair.reopen(ink, new int[]{1,3}, margins, lines, predict,
                (a,b) -> 0, "杭州"::equals));
        assertEquals(1, calls[0]);
    }

    @Test public void skipInitialHalfWhenTheSuffixRejectsEveryCandidate() throws Exception {
        List<float[][]> ink = asList(stroke(0,65), stroke(80,60), stroke(170,70));
        List<String> lines = asList("错市","措市");
        int[] calls = {0};
        InkLineRepair.Choices predict = (part, costs, reserve) -> {
            calls[0]++;
            assertSame(ink.get(1), part.get(0));
            return asList("州","舟");
        };
        double[][] margins = {{0,.2},null};
        assertSame(lines, InkLineRepair.reopen(ink, new int[]{2,3}, margins, lines, predict,
                (a,b) -> 0, "杭州"::equals));
        assertEquals(1, calls[0]);
    }

    @Test public void prefixSplitKeepsLeftToRightOutputWhenScoredBackwards() throws Exception {
        List<float[][]> ink = asList(stroke(0,65), stroke(80,60), stroke(170,70));
        List<String> lines = asList("错市","措市");
        InkLineRepair.Choices predict = (part, costs, reserve) ->
                part.get(0) == ink.get(0) ? asList("杭") : asList("州");
        assertEquals(asList("杭州市","错市","措市"), InkLineRepair.reopen(
                ink, new int[]{2,3}, new double[][]{{0,.2},null}, lines, predict,
                (a,b) -> "杭州市".contains(a+b) ? 2 : 0, "杭州"::equals));
    }

    @Test public void reuniteTwoRadicalsOnlyIfTheResultFitsNeighbours() throws Exception {
        List<float[][]> ink = asList(stroke(0,70),stroke(100,30),stroke(135,50));
        List<String> lines = asList("杭错错","航错错");
        int[] ends = {1,2,3};
        double[][] costs = {null,{0,.2},{0,.4}};
        InkLineRepair.Choices predict = (part, gaps, pool) -> {
            assertEquals(ink.subList(1,3), part);
            return asList("州");
        };
        assertEquals(asList("杭州","杭错错","航错错"),
                InkLineRepair.reopen(ink,ends,costs,lines,predict,LINKS,"杭州"::equals));
        assertSame(lines, InkLineRepair.reopen(ink,ends,costs,lines,predict,(a,b)->0,"杭州"::equals));
        assertSame(lines, InkLineRepair.reopen(ink,ends,costs,lines,predict,(a,b)->Double.NaN,"杭州"::equals));
    }
}
