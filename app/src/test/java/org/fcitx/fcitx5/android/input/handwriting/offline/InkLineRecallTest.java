// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToDoubleBiFunction;
import org.fcitx.fcitx5.android.input.handwriting.offline.InkLineContext.Pool;
import org.junit.Test;

public class InkLineRecallTest {
    private final List<String> lines = asList("𠀀甲乙", "𠀀甲丙", "𠀀甲丁");
    private final List<List<String>> groups = asList(
            asList("𠀀"), asList("甲"), asList("乙", "丙", "丁"));
    private final double[][] costs = {null, null, {0, 1, 2}};
    private final Pool[] pools = {new Pool(true), null, new Pool(true)};

    private List<String> edge(ToDoubleBiFunction<String, String> support) {
        return InkLineContext.endpoint(lines, groups, costs, pools, support);
    }

    @Test public void endpointRetainsEveryExistingChoiceAndFullCodePoints() {
        pools[2].offer(0x20001, 3.8);
        List<String> result = edge((l, r) -> r.equals("𠀁") ? 2.4 : 1.7);
        assertEquals("𠀀甲𠀁", result.remove(2));
        assertEquals(lines, result);
        assertSame(lines, edge((l, r) -> r.equals("𠀁") ? 2.4 : 1.9));
        assertSame(lines, edge((l, r) -> r.equals("𠀁") ? 2.4 : r.equals("甲") ? 0 : 1.7));
        assertSame(lines, edge(null));
    }

    @Test public void endpointRequiresUniqueEvidenceAndRespectsIndependentReordering() {
        pools[2].offer('戊', 4.01);
        pools[2].offer('己', Double.NaN);
        ToDoubleBiFunction<String, String> support = (a,b) -> "戊己庚".contains(b) ? 2.2 : 1.2;
        assertSame(lines, edge(support));
        pools[2].offer('己', 3.5);
        assertEquals("𠀀甲己", edge(support).get(2));
        costs[2] = null;
        assertSame(lines, edge(support));
        costs[2] = new double[]{0, 1, 2};
        pools[2].offer('庚', 3.4);
        assertSame(lines, edge(support));
    }

    @Test public void firstGlyphUsesTheForwardPairAndKeepsOnlyFiveReserves() {
        groups.set(0, asList("𠀀", "𠀁", "丁"));
        costs[0] = new double[]{0, .8, 1};
        for (int j = 0; j < 10; j++) pools[0].offer(0x5000 + j, 3 - .1 * j);
        assertEquals(5, pools[0].size());
        assertSame(lines, edge((a,b) -> a.codePointAt(0) == 0x5000 ? 2.4 : 1.6));
        pools[0].offer('戊', 1.2);
        assertEquals("戊甲乙", edge((a,b) -> (a + b).equals("戊甲") ? 2.4 : 1.6).get(2));
    }

    private static float[][] stroke(int x, int w) {
        return new float[][]{{x, 0}, {x + w, 100}};
    }

    private static final List<String> COMPACT = asList("𠀀田中", "𠀀申中");
    private final double[][] margins = {null, {0, .5}, null};
    private final List<float[][]> ink = asList(stroke(0,80), stroke(100,30), stroke(160,30), stroke(210,80));
    private static final ToDoubleBiFunction<String,String> LINKS =
            (a,b) -> "𠀀甲乙中".contains(a + b) ? 2 : 0;

    private List<String> split(InkLineRepair.Choices choices, ToDoubleBiFunction<String,String> support)
            throws Exception {
        return InkLineRepair.separatedPair(ink, new int[]{1,3,4}, margins, COMPACT, choices, support,
                groups, pools, word -> { throw new AssertionError("single strokes do not need vocabulary"); });
    }

    @Test public void separatedCursiveStrokesRequireAUniquePathAcrossThreeLinks() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        InkLineRepair.Choices predict = (part, margin, reserve) -> {
            assertEquals(1, part.size());
            assertNull(reserve);
            margin[1] = .4;
            return calls.getAndIncrement() % 2 == 0 ? asList("申", "甲") : asList("丙", "乙");
        };
        List<String> result = split(predict, LINKS);
        assertEquals(2, calls.get());
        assertEquals("𠀀甲乙中", result.remove(1));
        assertEquals(COMPACT, result);
        assertSame(COMPACT, split(predict, (a,b) -> (a+b).contains("田") ? 0 : 2));
        assertSame(COMPACT, split(predict, (a,b) -> a.equals("甲") ? 0 : LINKS.applyAsDouble(a,b)));
    }

    @Test public void radicalsKnownConnectionsAndConfirmedGlyphsCostNoPasses() throws Exception {
        InkLineRepair.Choices none = (part, margin, reserve) -> { throw new AssertionError(); };
        assertSame(COMPACT, split(none, null));
        assertSame(COMPACT, split(none, (a,b) -> a.equals("田") ? .001 : 0));
        margins[1] = null;
        assertSame(COMPACT, split(none, LINKS));
        margins[1] = new double[]{0, .6};
        ink.set(2, stroke(135,30));
        assertSame(COMPACT, split(none, LINKS));
    }

    @Test public void splitRequiresTwoKnownWordsAndABridgeAcrossTheirBoundary() throws Exception {
        List<float[][]> strokes = asList(stroke(0,60), stroke(80,40), stroke(87,33), stroke(124,47),
                stroke(190,65), stroke(270,65));
        List<String> before = asList("我卅公园", "我井公园");
        List<List<String>> words = asList(asList("我"), asList("卅","井"), asList("公"), asList("园"));
        AtomicInteger calls = new AtomicInteger();
        InkLineRepair.Choices predict = (part, margin, extra) -> {
            if (calls.getAndIncrement() % 2 == 0) {
                assertEquals(2, part.size());
                return asList("喜");
            }
            assertEquals(1, part.size());
            extra.offer('欢', 3.8);
            return asList("欠");
        };
        for (String missing : asList("", "喜欢", "欢公", "公园")) {
            List<String> result = InkLineRepair.separatedPair(strokes, new int[]{1,4,5,6},
                    new double[][]{null,{0,.4},null,null}, before, predict,
                    (a,b) -> (a+b).equals(missing) && missing.equals("欢公") ? 0 :
                            "我喜欢公园".contains(a+b) ? 2 : 0,
                    words, new Pool[4], word -> !word.equals(missing) && asList("喜欢","公园").contains(word));
            if (missing.isEmpty()) {
                assertEquals("我喜欢公园", result.remove(1));
                assertEquals(before, result);
            } else assertSame(before, result);
        }
        assertEquals(8, calls.get());
    }

    @Test public void competingWordsAndHighCombinedDeficitsCannotWin() {
        Pool b = new Pool(), c = new Pool(), d = new Pool();
        b.offer('甲', 2);
        c.offer('乙', 2);
        d.offer('丙', 2);
        assertNull(InkLineRepair.pairedWords("𠀀", b, c, d, (x,y) -> 2, w -> true));
        b.offer('丁', .2);
        assertEquals("𠀀丁乙丙", InkLineRepair.pairedWords("𠀀", b, c, d, (x,y) -> 2, w -> true));
        b.offer('戊', .4);
        assertNull(InkLineRepair.pairedWords("𠀀", b, c, d, (x,y) -> 2, w -> true));
    }
}
