// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import org.junit.Test;
import java.util.List;
import java.util.function.ToDoubleBiFunction;
import static java.util.Arrays.asList;
import static org.junit.Assert.*;

public class InkLineFrequencyTest {
    private static final List<List<String>> GROUPS = asList(asList("去"), asList("杭"), asList("洲", "州"));
    private static final List<String> LINES = asList("去杭洲", "去航洲", "去杭州");
    private static final ToDoubleBiFunction<String, String> LINKS = (a,b) -> b.equals("洲") ? 0 : 2;

    private static InkLineContext.Pool[] pools() {
        InkLineContext.Pool[] result = {
                new InkLineContext.Pool(true), new InkLineContext.Pool(), new InkLineContext.Pool(true)
        };
        result[2].frequent = '州';
        return result;
    }

    @Test public void wordCanRepairAnUnattestedJoinWithoutRemovingOldChoices() {
        assertEquals(asList("去杭州", "去杭洲", "去航洲"),
                InkLinePreference.connected(LINES, GROUPS, pools(), LINKS, "杭州"::equals));
        assertEquals("去杭洲", LINES.get(0));
        assertSame(LINES, InkLinePreference.connected(LINES, GROUPS, pools(), LINKS, w -> false));
    }

    @Test public void neverReplaceKnownWordRareJoinOrIndependentChoice() {
        assertSame(LINES, InkLinePreference.connected(LINES, GROUPS, pools(), LINKS,
                w -> w.equals("杭洲") || w.equals("杭州")));
        assertSame(LINES, InkLinePreference.connected(LINES, GROUPS, pools(), LINKS, "去杭洲"::equals));
        assertSame(LINES, InkLinePreference.connected(LINES, GROUPS, pools(),
                (a,b) -> b.equals("洲") ? .001 : 2, "杭州"::equals));
        assertSame(LINES, InkLinePreference.connected(LINES, GROUPS, pools(),
                (a,b) -> b.equals("州") ? Double.NaN : 0, "杭州"::equals));
        List<String> prior = asList("去杭周", "去杭洲");
        assertSame(prior, InkLinePreference.connected(prior, GROUPS, pools(), LINKS, "杭州"::equals));
    }

    @Test public void weakMiddleMustFitBothNeighbours() {
        InkLineContext.Pool[] pools = pools();
        pools[2].frequent = 0;
        pools[1].frequent = '航';
        assertSame(LINES, InkLinePreference.connected(LINES, GROUPS, pools,
                (a,b) -> b.equals("航") ? 2 : 0, "去航"::equals));
    }
}
