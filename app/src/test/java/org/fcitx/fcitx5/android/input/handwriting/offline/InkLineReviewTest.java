// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

import java.util.*;
import java.util.function.ToDoubleBiFunction;
import org.junit.Test;

public class InkLineReviewTest {
    private final Set<String> words = new HashSet<>(asList("春天","秋天","出发","出行","山间","风景","风景区"));
    private final ToDoubleBiFunction<String, String> links =
            (a,b) -> a.equals("错") || b.equals("错") ? 0 : 2;

    @Test public void localRepairRequiresOneUncontestedWordAndEveryAdjacentLink() {
        List<String> lines = asList("去杭洲", "去杭舟", "去杭州");
        ToDoubleBiFunction<String, String> pairs = (a,b) -> a.length() + b.length() > 2 || b.equals("洲") ? 0 : 2;
        assertEquals(asList("去杭州", "去杭洲", "去杭舟"),
                InkLinePreference.review(lines, null, pairs, "杭州"::equals));
        assertSame(lines, InkLinePreference.review(lines, null, pairs, s -> s.equals("杭州") || s.equals("杭舟")));
        assertSame(lines, InkLinePreference.review(lines, null, pairs, s -> s.equals("杭州") || s.equals("杭洲")));
        assertSame(lines, InkLinePreference.review(lines, null, (a,b) -> a.length() + b.length() == 2 ? 1 : 0, "杭州"::equals));
        assertSame(lines, InkLinePreference.review(lines, "去杭洲", pairs, "杭州"::equals));
        List<String> both = asList("杭洲行", "杭州行");
        assertSame(both, InkLinePreference.review(both, null,
                (a,b) -> a.length() + b.length() > 2 || b.equals("洲") ? 0 : a.equals("洲") ? 3 : 2, "杭州"::equals));
    }

    @Test public void checkTailOnlyWhenFrontHasNoReliableReading() {
        List<String> tail = asList("春错出发", "春错出行", "春错出门", "春错出游", "春天出发");
        assertEquals("春天出发", InkLinePreference.review(tail, null, links, words::contains).get(0));
        List<String> lead = asList("春错出发", "秋天出行", "春错出门", "春错出游", "春天出发");
        assertEquals("秋天出行", InkLinePreference.review(lead, null, links, words::contains).get(0));
    }

    @Test public void wordTokenNeedsItsOwnNeighbourAndAnUncontestedReading() {
        List<String> lines = asList("到杭洲了", "到杭州了", "到杭周了");
        Set<String> dict = new HashSet<>(asList("杭州", "杭周"));
        ToDoubleBiFunction<String, String> strong = (a,b) -> a.equals("杭州") && b.equals("了") ? 2 : 0;
        assertEquals(asList("到杭州了", "到杭洲了", "到杭周了"),
                InkLinePreference.review(lines, null, strong, dict::contains));
        assertSame(lines, InkLinePreference.review(lines, null, (a,b) -> .001, dict::contains));
        assertSame(lines, InkLinePreference.review(lines, null, (a,b) -> 2, dict::contains));
        assertSame(lines, InkLinePreference.review(lines, null, (a,b) -> Double.NaN, dict::contains));
        assertSame(lines, InkLinePreference.review(lines, lines.get(0), strong, dict::contains));
        assertSame(lines, InkLinePreference.review(lines, null, strong, w -> false));
        dict.add(lines.get(0));
        assertSame(lines, InkLinePreference.review(lines, null, strong, dict::contains));
    }

    @Test public void rescuesOnlyOneWellConnectedReadingIncludingAnAcceptedRasterLine() {
        List<String> lines = asList("春错出发", "春错出行", "春天出发", "春日出游");
        assertEquals(asList("春天出发", "春错出发", "春错出行", "春日出游"),
                InkLinePreference.review(lines, null, links, words::contains));
        assertEquals("春错出发", lines.get(0));
        assertSame(lines, InkLinePreference.review(lines, "秋天出发", links, words::contains));
        assertSame(lines, InkLinePreference.review(lines, null, (a,b) -> .001, words::contains));
        assertSame(lines, InkLinePreference.review(lines, null, null, words::contains));
        assertSame(lines, InkLinePreference.review(lines, null, links, "出发"::equals));
        assertSame(lines, InkLinePreference.review(lines, null,
                (a,b) -> a.equals("春") ? Double.NaN : links.applyAsDouble(a,b), words::contains));
        assertEquals(asList("春天出发","错错出发","错错出行"),
                InkLinePreference.review(asList("错错出发","错错出行"),
                        "春天出发", links, words::contains));
    }

    @Test public void protectsValidWordsAndRequiresEvidenceForALongerPartition() {
        List<String> real = asList("秋天出行", "春天出发");
        assertSame(real, InkLinePreference.review(real, null, links, words::contains));
        List<String> shortLine = asList("春错发", "春天出发");
        assertEquals("春天出发", InkLinePreference.review(shortLine, null, links, words::contains).get(0));
        List<String> noWord = asList("春错发", "春日出发");
        assertSame(noWord, InkLinePreference.review(noWord, null, links, words::contains));
        List<String> two = asList("春错", "春天");
        assertSame(two, InkLinePreference.review(two, null, links, words::contains));
    }

    @Test public void salvagesAnEndpointAfterAnInteriorCorrectionWithoutChangingTheLeader() {
        List<String> lines = asList("山间风错", "山问风错");
        InkLineContext.Pool pool = new InkLineContext.Pool(true);
        pool.offer('景', 1.8);
        InkLineContext.Pool[] extra = {null, null, null, pool};
        double[][] digits = {null, {0,.6,1.2}, null, {0,.3,.6}};
        List<String> out = InkLineCompletion.isolated(lines, digits, extra,
                (a,b) -> a.equals("间") ? .001 : links.applyAsDouble(a,b), words::contains);
        assertEquals("山间风景", out.remove(2));
        assertEquals(lines, out);
        assertSame(lines, InkLineCompletion.isolated(lines, digits, extra, links, s -> false));
        digits[3][1] = 2;
        assertSame(lines, InkLineCompletion.isolated(lines, digits, extra, links, words::contains));
    }

    @Test public void twoMissingEdgesMustMeetAtTheSameAmbiguousGlyph() {
        List<String> lines = asList("山间错景", "山问错景", "山间错影", "山门错景");
        InkLineContext.Pool pool = new InkLineContext.Pool();
        pool.offer('风', 1.2);
        InkLineContext.Pool[] extra = {null, null, pool, null};
        double[][] costs = {null, null, {0,.5,.7}, null};
        List<String> out = InkLineCompletion.isolated(lines, costs, extra, links, words::contains);
        assertEquals("山间风景", out.remove(3));
        assertEquals(lines, out);
        assertSame(lines, InkLineCompletion.isolated(lines, costs, extra,
                (a,b) -> a.equals("山") ? 0 : links.applyAsDouble(a,b), words::contains));
        assertSame(lines, InkLineCompletion.isolated(lines, costs, extra,
                (a,b) -> b.equals("风") ? .001 : links.applyAsDouble(a,b), words::contains));
    }

    @Test public void broadPairReserveIsManualOnlyAndRequiresAnUnambiguousAnchor() {
        InkLineContext.Pool extra = InkLineContext.Pool.forPair();
        assertTrue(extra.collect(.5));
        assertFalse(extra.collect(2));
        extra.offer('秋', 3.7);
        extra.offer('春', 4.4);
        InkLineContext.Pool[] reserves = {extra, null};
        double[][] costs = {{0,.5,.8},null};
        List<String> lines = asList("杏天","查天");
        List<String> offered = InkLineCompletion.pairs(lines, costs, reserves,
                (a,b) -> a.equals("秋") ? 2.1 : 2.5, words::contains);
        assertEquals(asList("杏天","查天","春天","秋天"), offered);
        assertSame(lines, InkLineCompletion.pairs(lines, costs, reserves, (a,b) -> .001, words::contains));
        assertSame(lines, InkLineCompletion.pairs(lines, costs, reserves, links, s -> false));
        costs[1] = new double[]{0,.5,.8};
        assertSame(lines, InkLineCompletion.pairs(lines, costs, reserves, links, words::contains));
    }

    private static float[][] stroke(float x1, float y1, float x2, float y2) {
        return new float[][]{{x1,y1}, {x2,y2}};
    }

    @Test public void compactPairRequiresTwoBalancedBoxesAndAClearGap() {
        List<float[][]> ink = asList(stroke(0,0,60,100), stroke(10,20,35,50), stroke(20,50,55,40),
                stroke(70,15,135,95), stroke(80,65,90,40), stroke(105,45,120,30));
        assertTrue(InkLineRepair.compactPair(ink, 3));
        assertFalse(InkLineRepair.compactPair(ink, 2));
        ink.set(3, stroke(58,15,135,95));
        assertFalse(InkLineRepair.compactPair(ink, 3));
        List<String> lines = asList("错字","春天","错天","秋天","出发");
        assertEquals(asList("春天","秋天"), InkLineCompletion.manual(lines, links, words::contains));
        assertTrue(InkLineCompletion.manual(lines, null, words::contains).isEmpty());
        assertTrue(InkLineCompletion.manual(lines, (a,b) -> .001, words::contains).isEmpty());
    }

    @Test public void joinsOnlyTheWeakSeamWithoutRecomputingOtherGlyphs() throws Exception {
        List<float[][]> ink = asList(stroke(0,0,50,80),
                stroke(86,10,138,95), stroke(89,20,121,70), stroke(91,35,124,50),
                stroke(144,30,176,86), stroke(151,40,169,60),
                stroke(195,0,270,100));
        int[] ends = {1,4,6,7};
        double[][] costs = {null, {0,.7,.8}, {0,.4,.9}, null};
        List<String> lines = asList("去错错天","去错错田");
        int[] count = {0};
        InkLineRepair.Choices joined = (strokes, margins, pool) -> {
            count[0]++;
            assertEquals(ink.subList(1,6),strokes);
            margins[1] = 3;
            return asList("春","香");
        };
        assertEquals(asList("去错错天","去错错田","去春天"),
                InkLineRepair.join(ink, ends, costs, lines.get(0), lines, joined, links, words::contains));
        assertSame(lines, InkLineRepair.join(ink, ends, costs, lines.get(0), lines, joined, (a,b) -> .001, words::contains));
        costs[1][1] = 3;
        assertSame(lines, InkLineRepair.join(ink, ends, costs, lines.get(0), lines, joined, links, words::contains));
        assertEquals(1, count[0]);
    }

    @Test public void aVerifiedFragmentCannotInvalidateVisualMarginsOrDisplaceVerifiedLeaders() throws Exception {
        List<float[][]> ink = asList(stroke(0,0,50,80),
                stroke(86,10,138,95), stroke(89,20,121,70), stroke(91,35,124,50),
                stroke(144,30,176,86), stroke(151,40,169,60), stroke(195,0,270,100));
        int[] ends = {1,4,6,7};
        double[][] costs = {null, {0,.7,.8}, {0,.4,.9}, null};
        List<String> ranked = asList("去好地方", "去好地天", "去好地田", "去错错方");
        int[] calls = {0};
        InkLineRepair.Choices recognize = (strokes, margins, pool) -> {
            calls[0]++;
            return Collections.singletonList("春");
        };
        assertEquals(asList("去好地方", "去好地天", "去好地田", "去春天", "去错错方"),
                InkLineRepair.join(ink, ends, costs, "去错错天", ranked, recognize, links, words::contains));
        assertSame(ranked, InkLineRepair.join(ink, ends, costs, ranked.get(0), ranked, recognize, links, words::contains));
        assertEquals(1, calls[0]);
    }
}
