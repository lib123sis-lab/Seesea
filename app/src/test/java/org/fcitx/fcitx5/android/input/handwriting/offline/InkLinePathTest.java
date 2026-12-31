// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

import java.util.List;
import java.util.function.ToDoubleBiFunction;
import org.junit.Test;

public class InkLinePathTest {
    private final List<String> lines = asList("日术干木", "日天干木", "冬术干木", "日术小木", "日术干风");
    private final List<List<String>> groups = asList(asList("日", "冬", "春"), asList("术", "天"),
            asList("干", "小"), asList("木"));
    private final double[][] margins = {{0, .8, .3}, {0, .5}, {0, .4}, {0}};
    private final InkLineContext.Pool[] pools = {null, null, null, new InkLineContext.Pool(true)};
    private final ToDoubleBiFunction<String, String> support = (a, b) ->
            asList("春天", "冬天", "小风").contains(a + b) ? 2 : (a + b).equals("天小") ? .1 : 0;

    private List<String> add(List<String> input, ToDoubleBiFunction<String, String> links) {
        InkLinePath path = new InkLinePath();
        path.collect(input, groups, margins, pools, links, "小风"::equals);
        return path.appendTo(input);
    }

    @Test public void twoSupportedPathsGoBehindAllExistingChoices() {
        pools[3].offer('风', 1);
        List<String> result = add(lines, support);
        assertEquals(lines, result.subList(0, lines.size()));
        assertEquals(asList("春天小风", "冬天小风"), result.subList(lines.size(), result.size()));
        assertSame(result, add(result, support));
        assertSame(lines, add(lines, (a,b) -> (a+b).equals("日术") ? .001 : support.applyAsDouble(a,b)));
        List<String> shortList = lines.subList(0, 4);
        assertSame(shortList, add(shortList, support));
    }

    @Test public void originalRetryCanOfferTheSamePathAtRankTwoWithoutDuplication() {
        pools[3].offer('风', 1);
        InkLinePath path = new InkLinePath();
        path.collect(lines, groups, margins, pools, support, "小风"::equals);
        List<String> regrouped = new java.util.ArrayList<>(lines);
        regrouped.add(1, "春天小风");
        List<String> result = path.appendTo(regrouped);
        assertEquals(regrouped, result.subList(0, regrouped.size()));
        assertEquals(regrouped.size() + 1, result.size());
        assertEquals("冬天小风", result.get(regrouped.size()));
    }

    @Test public void unsupportedOrWeakLinksCannotBeFilledByWordsAlone() {
        pools[3].offer('风', 1);
        assertSame(lines, add(lines, null));
        assertSame(lines, add(lines, (a,b) -> Math.min(.01, support.applyAsDouble(a,b))));
        assertSame(lines, add(lines, (a,b) -> (a+b).equals("天小") ? Double.NaN : support.applyAsDouble(a,b)));
        InkLinePath noWords = new InkLinePath();
        noWords.collect(lines, groups, margins, pools, support, word -> false);
        assertSame(lines, noWords.appendTo(lines));
    }

    @Test public void everyGlyphMustHaveVisualEvidenceWithinTheOrdinaryMargin() {
        assertSame(lines, add(lines, support));
        pools[3].offer('风', 3.5);
        assertSame(lines, add(lines, support));
        pools[3].offer('风', 1);
        margins[1] = null;
        assertSame(lines, add(lines, support));
    }
}
