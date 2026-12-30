// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class InkLineAlternativesTest {
    private final List<List<String>> groups = asList(
            asList("今", "令"), asList("夭", "天"), asList("天", "夭"), asList("气", "汽"));
    private final List<String> original = asList(
            "今夭天气", "令夭天气", "今天天气", "今夭夭气", "今夭夭汽", "今天夭气", "令天天气", "今夭天汽");

    @Test public void preserveLeaderAndOnlyRecombineAvailableGlyphs() {
        List<String> before = new ArrayList<>(original);
        List<String> ranked = InkLineAlternatives.order(groups, original,
                (a,b) -> "今天天气".contains(a + b) ? 1 : 0);
        assertEquals(before, original);
        assertEquals("今夭天气", ranked.get(0));
        assertEquals("今天天气", ranked.get(1));
        assertEquals(ranked.size(), new HashSet<>(ranked).size());
        assertTrue(ranked.size() <= 8);
        for (String line : ranked) {
            assertEquals(4, line.length());
            for (int i = 0; i < 4; i++) assertTrue(groups.get(i).contains(line.substring(i, i + 1)));
        }
    }

    @Test public void visualNearTieResolvedByContextKeepsOriginalSecond() {
        double[][] costs = {{0, 3}, {0, .4}, {0, 3}, {0, 3}};
        List<String> ranked = InkLineAlternatives.order(groups, original,
                (a,b) -> "今天天气".contains(a + b) ? 1 : 0, costs);
        assertEquals(asList("今天天气", "今夭天气"), ranked.subList(0, 2));
        assertEquals(ranked.size(), new HashSet<>(ranked).size());
        assertEquals("今夭天气", original.get(0));
        assertSame(original, InkLineAlternatives.order(groups, original, null, costs));
    }

    @Test public void verifiedOrVisuallyClearGlyphNeverLosesToOneStrongPair() {
        for (double[] second : asList(null, new double[]{0, 2.5})) {
            double[][] costs = {{0, 3}, second, {0, 3}, {0, 3}};
            List<String> ranked = InkLineAlternatives.order(groups, original,
                    (a,b) -> "今天".equals(a + b) ? 1 : 0, costs);
            assertEquals(original.get(0), ranked.get(0));
            assertTrue(ranked.contains("今天天气"));
        }
    }

    @Test public void attestedRarePairCannotBeDisplacedByFrequencyAlone() {
        double[][] costs = {{0, 3}, {0, .3}, {0, 3}, {0, 3}};
        List<String> ranked = InkLineAlternatives.order(groups, original,
                (a,b) -> "今天".equals(a + b) ? 1 : "今夭".equals(a + b) ? .001 : 0, costs);
        assertEquals(original.get(0), ranked.get(0));
    }

    @Test public void tiedReadingsOrMultipleChangesCannotReplaceOriginal() {
        double[][] costs = {{0, .1}, {0, .1}, {0, 3}, {0, 3}};
        for (String evidence : asList("今天令夭", "令天")) {
            List<String> ranked = InkLineAlternatives.order(groups, original,
                    (a,b) -> evidence.contains(a + b) ? 1 : 0, costs);
            assertEquals(original.get(0), ranked.get(0));
        }
    }

    @Test public void unavailableOrIndiscriminateSignalLeavesOrderUntouched() {
        assertSame(original, InkLineAlternatives.order(groups, original, null));
        assertSame(original, InkLineAlternatives.order(groups, original, (a,b) -> 0));
        assertSame(original, InkLineAlternatives.order(groups, original, (a,b) -> Double.NaN));
        assertSame(original, InkLineAlternatives.order(groups, original, (a,b) -> .75));
    }

    @Test public void shortAmbiguitiesNeverConsultPairData() {
        for (int count = 2; count <= 3; count++) {
            List<String> shortList = asList("今夭天气".substring(0, count), "令夭天气".substring(0, count));
            assertSame(shortList, InkLineAlternatives.order(groups.subList(0, count), shortList,
                    (a,b) -> { throw new AssertionError("short phrase consulted scorer"); }));
        }
    }

    @Test public void eachBoundaryUsesAtMostNineLookupsAndKeepsWholeLine() {
        List<List<String>> wide = new ArrayList<>();
        for (int i = 0; i < 12; i++) wide.add(asList("甲", "乙", "丙"));
        List<String> input = asList("甲甲甲甲甲甲甲甲甲甲甲甲", "乙甲甲甲甲甲甲甲甲甲甲甲");
        AtomicInteger calls = new AtomicInteger();
        List<String> ranked = InkLineAlternatives.order(wide, input, (a,b) -> {
            calls.incrementAndGet();
            return a.equals(b) ? .5 : 1.;
        });
        assertEquals(11 * 9, calls.get());
        assertEquals(input.get(0), ranked.get(0));
        assertTrue(ranked.size() <= 8);
        for (String word : ranked) assertEquals(12, word.length());
    }
}
