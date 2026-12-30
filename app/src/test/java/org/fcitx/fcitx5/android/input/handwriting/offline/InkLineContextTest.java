// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import org.junit.Test;
import java.util.*;
import java.util.function.ToDoubleBiFunction;
import static org.junit.Assert.*;

public class InkLineContextTest {
    private final List<String> lines = Arrays.asList("我在杭洲站", "原二", "原三", "原四", "原五", "原六");
    private final List<List<String>> groups = Arrays.asList(
            Arrays.asList("我"), Arrays.asList("在"), Arrays.asList("杭"),
            Arrays.asList("洲", "舟", "周"), Arrays.asList("站"));
    private final double[][] costs = {null, null, null, {0, .1, .3}, null};
    private final InkLineContext.Pool[] pools = {null, null, null, new InkLineContext.Pool(), null};
    private static final ToDoubleBiFunction<String, String> LINKS = (a, b) ->
            a.equals("洲") ? 0.0 : 2.0;

    @Test public void preservesEntireFrontAndInsertionIsBounded() {
        for (int j = 0; j < 150; j++) pools[3].offer(0x5000 + j, 2.8);
        pools[3].offer('州', 1.7);
        List<String> out = InkLineContext.add(lines, groups, costs, pools, LINKS, false);
        assertEquals(lines.subList(0, 5), out.subList(0, 5));
        assertEquals("我在杭州站", out.get(5));
        assertEquals("原六", out.get(6));
        assertEquals(6, lines.size());
    }

    @Test public void confirmedRecoveryKeepsOriginalFirstAndSupportsSupplementaryGlyph() {
        pools[3].offer(0x20000, 1.7);
        List<String> out = InkLineContext.add(lines, groups, costs, pools, LINKS, true);
        assertEquals(lines.get(0), out.get(0));
        assertEquals("我在杭" + new String(Character.toChars(0x20000)) + "站", out.get(1));
    }

    @Test public void uniqueBridgeCanReachSecondWithoutReplacingAnyExistingChoice() {
        pools[3].offer('州', 1.7);
        List<String> out = InkLineContext.add(lines, groups, costs, pools, (a,b) ->
                groups.get(3).contains(a) ? 0 : 2, false);
        assertEquals(lines.get(0), out.get(0));
        assertEquals("我在杭州站", out.get(1));
        out.remove(1);
        assertEquals(lines, out);
    }

    @Test public void evenRareExistingBridgeProtectsFrontSlots() {
        pools[3].offer('州', 1.7);
        List<String> out = InkLineContext.add(lines, groups, costs, pools, (a,b) -> {
            if (a.equals("舟")) return .001;
            return groups.get(3).contains(a) ? 0 : 2;
        }, false);
        assertEquals(lines.subList(0, 5), out.subList(0, 5));
        assertEquals("我在杭州站", out.get(5));
    }

    @Test public void willNotGuessWhenEvidenceIsWeakOrAmbiguous() {
        pools[3].offer('州', 1.7);
        assertSame(lines, InkLineContext.add(lines, groups, costs, pools, null, false));
        assertSame(lines, InkLineContext.add(lines, groups, costs, pools, (a,b) -> 0, false));
        assertSame(lines, InkLineContext.add(lines, groups, costs, pools,
                (a,b) -> a.equals("州") ? 0 : LINKS.applyAsDouble(a,b), false));
        assertSame(lines, InkLineContext.add(lines, groups, costs, pools,
                (a,b) -> a.equals("我") ? 0 : LINKS.applyAsDouble(a,b), false));
        pools[3].offer('粥', 1.9);
        assertSame(lines, InkLineContext.add(lines, groups, costs, pools, LINKS, false));
    }

    @Test public void leavesOtherAmbiguitiesAndConfirmedCorrectionsAlone() {
        pools[3].offer('州', 1.7);
        costs[1] = new double[]{0, .4};
        assertSame(lines, InkLineContext.add(lines, groups, costs, pools, LINKS, true));
        costs[1] = null;
        costs[3] = null;
        assertSame(lines, InkLineContext.add(lines, groups, costs, pools, LINKS, true));
    }
}
