// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;
import org.junit.Test;
import static java.util.Arrays.asList;
import static org.junit.Assert.*;

public class InkLineWordTest {
    private final List<List<String>> groups = asList(asList("杭","航","行"), asList("空"));
    private final double[][] margins = {{0,.4,.6}, null};
    private final InkLineContext.Pool[] pools = {null,null};
    private final List<String> lines = asList("杭空","行空","航空");
    private final ToDoubleBiFunction<String,String> link = (a,b) -> a.equals("杭") ? 2 : 0;

    private List<String> read(Predicate<String> known, ToDoubleBiFunction<String,String> support) {
        return InkLinePreference.completeWord(lines, groups, margins, pools, support, known);
    }

    @Test public void attestedTokenCanBeAbsentFromCharacterBigrams() {
        assertEquals(asList("航空","杭空","行空"), read("航空"::equals, link));
        assertEquals("杭空", lines.get(0));
        assertSame(lines, read(a -> a.equals("航空") || a.equals("行空"), link));
        assertSame(lines, read(a -> true, link));
        assertSame(lines, read("航空"::equals, null));
        assertSame(lines, read("航空"::equals, (a,b) -> Double.NaN));
        assertSame(lines, read("航空"::equals, (a,b) -> .001));
        margins[0][1] = 2;
        assertSame(lines, read("航空"::equals, link));
    }

    @Test public void reserveCanSupplyOneMissingGlyphWithoutDroppingOtherChoices() {
        pools[0] = new InkLineContext.Pool();
        pools[0].offer('天', 1.3);
        assertEquals(asList("天空","杭空","行空","航空"),read("天空"::equals,link));
        assertSame(lines, read("天空"::equals, (a,b) -> a.equals("杭") ? 3 : 0));
        margins[0] = null;
        assertSame(lines, read("天空"::equals,link));
    }

    @Test public void keepLongPhrasesAndPreviousCorrectionsIntact() {
        List<List<String>> source = asList(asList("去"),asList("杭","航"),asList("空"),asList("港"));
        List<String> input = asList("去杭空港","原候选");
        double[][] costs = {null, {0,.2}, null, null};
        InkLineContext.Pool[] reserve = new InkLineContext.Pool[4];
        assertEquals(asList("去航空港","去杭空港","原候选"),
                InkLinePreference.completeWord(input, source, costs, reserve, link, "航空"::equals));
        assertSame(input,InkLinePreference.completeWord(input, source, costs, reserve, link,
                word -> word.equals("航空") || word.equals("杭空港")));
        List<String> changed = asList("去晴空港","原候选");
        assertSame(changed,InkLinePreference.completeWord(changed, source, costs, reserve, link, "航空"::equals));
        List<String> recut = asList("去空港","原候选");
        assertSame(recut,InkLinePreference.completeWord(recut, source, costs, reserve, link, "航空"::equals));
    }
}
