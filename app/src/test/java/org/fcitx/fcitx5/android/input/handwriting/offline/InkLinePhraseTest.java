// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;
import org.fcitx.fcitx5.android.input.handwriting.offline.InkLineContext.Pool;
import org.junit.Test;

public class InkLinePhraseTest {
    private final List<String> lines = asList("不页而同", "不须而同", "不顷而同", "小页而同", "小须而同");
    private final List<List<String>> groups = asList(asList("不"), asList("页","须","顷"),
            asList("而"), asList("同"));
    private final double[][] costs = {null, {0,.2,.8}, null, null};
    private final Pool[] pools = {new Pool(true), new Pool(), new Pool(), new Pool(true)};
    private final ToDoubleBiFunction<String,String> support = (a,b) -> a.equals("页") || b.equals("页") ? 0 : 2;
    private final Predicate<String> known = word -> word.equals("不约而同");

    private List<String> recall(ToDoubleBiFunction<String,String> pairs, Predicate<String> word) {
        return InkLineContext.phrase(lines, groups, costs, pools, pairs, word);
    }

    @Test public void oneVisualSubstitutionKeepsBothLeadersAndEveryExistingAlternative() {
        pools[1].offer('约', 3.8);
        assertEquals(0, pools[1].size());
        List<String> out = recall(support, known);
        assertEquals("不约而同", out.remove(2));
        assertEquals(lines, out);
        assertSame(lines, recall(null, known));
        assertSame(lines, recall(support, word -> false));
        assertSame(lines, recall(support, word -> true));
        assertSame(lines, recall((a,b) -> b.equals("约") ? 0 : support.applyAsDouble(a,b), known));
        assertSame(lines, recall((a,b) -> a.equals("约") ? Double.NaN : support.applyAsDouble(a,b), known));
    }

    @Test public void tiedOrAlreadyPresentSubstitutionsDoNotTakeSlots() {
        pools[1].offer('约', 2.1);
        pools[1].offer('言', 2.3);
        assertSame(lines, recall(support, word -> known.test(word) || word.equals("不言而同")));
        lines.set(4, "不约而同");
        assertSame(lines, recall(support, known));
    }

    @Test public void independentScoresMustRemainAlignedAndWeakVisualCandidatesStayOut() {
        pools[1].offer('约', 4.1);
        assertSame(lines, recall(support, known));
        pools[1].offer('约', 3.7);
        costs[1] = null;
        assertSame(lines, recall(support, known));
        costs[1] = new double[]{0,2,3};
        assertSame(lines, recall((a,b) -> 2, known));
    }

    @Test public void endpointsRetainFiveOrdinaryChoicesAndCanRecoverSupplementaryGlyphs() {
        pools[0].offer(0x20001, 3.6);
        for (int i = 0; i < 9; i++) pools[0].offer(0x5100+i, .5+i*.1);
        assertEquals(5, pools[0].size());
        assertEquals(0x5100, pools[0].letter(0).codePointAt(0));
        costs[0] = new double[]{0,.3,.45};
        groups.set(0, asList("不","小","下"));
        List<String> out = recall((a,b) -> a.equals("不") ? 0 : 2, word -> word.equals("𠀁页而"));
        assertEquals("𠀁页而同", out.remove(2));
        assertEquals(lines, out);
    }

    @Test public void boundedLookupsSearchOnlyOnePositionAndStopBeforeRankSeventeen() {
        for (int i = 0; i < 100; i++) pools[1].offer(0x5200+i, 1+i*.01);
        pools[1].offer('约', 3.8);
        AtomicInteger calls = new AtomicInteger();
        assertSame(lines, recall(support, word -> { calls.incrementAndGet(); return known.test(word); }));
        assertTrue(calls.get() > 0 && calls.get() <= 14*3);
        assertEquals(61, pools[1].size());
    }
}
