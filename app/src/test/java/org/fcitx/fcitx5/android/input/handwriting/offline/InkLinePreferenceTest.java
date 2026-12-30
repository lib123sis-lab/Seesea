// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;
import org.junit.Test;

public class InkLinePreferenceTest {
    private final List<List<String>> groups = asList(asList("𠀀"), asList("杏", "春", "青"), asList("天"));
    private final double[][] costs = {null, {0, .7, 1.1}, null};
    private final List<String> lines = asList("𠀀杏天", "𠀀春天", "𠀀青天", "𠀀杏夭", "𠀀春夭");
    private final ToDoubleBiFunction<String,String> links = (a,b) -> a.equals("杏") ? 0 : 2;

    private List<String> rank(ToDoubleBiFunction<String,String> pairs, Predicate<String> known) {
        return InkLinePreference.order(lines, groups, costs, false, pairs, known);
    }

    @Test public void uniqueThirdKeepsAllOtherChoicesAndOriginalInput() {
        List<String> ranked = rank(links, "青天"::equals);
        assertEquals(asList("𠀀青天", "𠀀杏天", "𠀀春天", "𠀀杏夭", "𠀀春夭"), ranked);
        assertEquals("𠀀杏天", lines.get(0));
        assertEquals("𠀀春天", rank(links, "春天"::equals).get(0));
    }

    @Test public void tiesRarePairsAndUnavailableEvidenceKeepTheVisualLeader() {
        assertSame(lines, rank(links, word -> word.equals("春天") || word.equals("青天")));
        assertSame(lines, rank(links, word -> word.equals("春天") || word.equals("杏天")));
        assertSame(lines, rank((a,b) -> a.equals("杏") ? .001 : 2, "春天"::equals));
        assertSame(lines, rank((a,b) -> a.equals("春") ? Double.NaN : links.applyAsDouble(a,b), "春天"::equals));
        assertSame(lines, rank(null, word -> { throw new AssertionError(); }));
        costs[1] = null;
        assertSame(lines, rank(links, "春天"::equals));
    }

    @Test public void linkedLeaderRequiresAWordAndSubstantialSupport() {
        assertSame(lines, rank((a,b) -> 2, "春天"::equals));
        assertSame(lines, rank((a,b) -> a.equals("春") ? 2.5 : 1.5, word -> false));
        assertEquals("𠀀春天", rank((a,b) -> a.equals("春") ? 2.5 : 1.5, "春天"::equals).get(0));
        assertEquals("𠀀春天", rank((a,b) -> 2, "𠀀春天"::equals).get(0));
    }

    @Test public void onlyTheActualSecondGlyphCanResolveAnAmbiguousTwoCharacterWord() {
        List<String> choices = asList("杏天", "春天", "青天");
        List<List<String>> shortGroups = groups.subList(1, 3);
        double[][] shortCosts = {costs[1], null};
        assertSame(choices, InkLinePreference.order(choices, shortGroups, shortCosts, false, links, "青天"::equals));
        assertEquals("春天", InkLinePreference.order(choices, shortGroups, shortCosts, false, links, "春天"::equals).get(0));
        shortCosts[0][1] = 2;
        assertSame(choices, InkLinePreference.order(choices, shortGroups, shortCosts, false, links, "春天"::equals));
    }

    @Test public void onlyAGeometryApprovedSplitWithTwoWordsAndStrongLinksCanLead() {
        List<String> before = asList("明月行", "明天出行", "明月星");
        ToDoubleBiFunction<String,String> pairs = (a,b) -> "明天出行".contains(a+b) ? 2 : 0;
        Predicate<String> known = word -> word.equals("明天") || word.equals("出行");
        List<List<String>> cuts = asList(asList("明"), asList("月","田"), asList("行"));
        assertEquals(asList("明天出行", "明月行", "明月星"),
                InkLinePreference.order(before, cuts, costs, true, pairs, known));
        assertSame(before, InkLinePreference.order(before, cuts, costs, false, pairs, known));
        assertSame(before, InkLinePreference.order(before, cuts, costs, true, pairs, "明天"::equals));
        assertSame(before, InkLinePreference.order(before, cuts, costs, true,
                (a,b) -> (a+b).equals("天出") ? .001 : pairs.applyAsDouble(a,b), known));
    }

    @Test public void unrelatedWordsAndEditsToTwoPositionsDoNotCount() {
        List<String> before = asList("春天杏", "春天来", "春夭来");
        double[][] margins = {null, {0, .2}, {0, .1}};
        List<List<String>> letters = asList(asList("春"), asList("天", "夭"), asList("杏", "来"));
        assertSame(before, InkLinePreference.order(before, letters, margins, false,
                (a,b) -> b.equals("杏") ? 0 : 2, word -> word.equals("春天") || word.equals("春夭来")));
    }
}
