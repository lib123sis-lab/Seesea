// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import org.junit.Test;
import java.util.*;
import java.util.function.ToDoubleBiFunction;
import static org.junit.Assert.*;

public class InkLineCompletionTest {
    private static final ToDoubleBiFunction<String, String> LINKS =
            (a,b) -> b.equals("错") || a.equals("错") ? 0 : 2.0;

    private final List<String> lines = Arrays.asList("我错舟出发", "另一个选项", "原三", "原四");
    private final List<List<String>> groups = Arrays.asList(
            Arrays.asList("我"), Arrays.asList("错", "京", "石"), Arrays.asList("舟", "州"),
            Arrays.asList("出"), Arrays.asList("发"));
    private final double[][] costs = {null, {0,.2,.5}, {0,1.1}, null, null};
    private final InkLineContext.Pool[] pools = {null, new InkLineContext.Pool(), null, null, null};

    @Test public void insertsUniqueSupportedPairWithoutChangingExistingOrder() {
        pools[1].offer('杭', .8);
        List<String> out = InkLineCompletion.add(lines, groups, costs, pools, LINKS, "杭州"::equals);
        assertEquals("我杭州出发", out.remove(2));
        assertEquals(lines, out);
        assertSame(lines, InkLineCompletion.add(lines, groups, costs, pools, LINKS, s -> false));
    }

    @Test public void tiesAndWeakEdgesLeaveAllChoicesAlone() {
        pools[1].offer('杭', .8);
        pools[1].offer('苏', .9);
        assertSame(lines, InkLineCompletion.add(lines, groups, costs, pools, LINKS,
                s -> "杭州".equals(s) || "苏州".equals(s)));
        for (double weak : new double[]{.001, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertSame(lines, InkLineCompletion.add(lines, groups, costs, pools,
                    (a,b) -> "杭".equals(b) ? weak : LINKS.applyAsDouble(a,b), "杭州"::equals));
        }
        assertSame(lines, InkLineCompletion.add(lines, groups, costs, pools, null, s -> true));
    }

    @Test public void protectsRareExistingPairsAndIndependentGlyphs() {
        pools[1].offer('杭', .8);
        assertSame(lines, InkLineCompletion.add(lines, groups, costs, pools,
                (a,b) -> b.equals("错") ? .001 : LINKS.applyAsDouble(a,b), "杭州"::equals));
        costs[1] = null;
        assertSame(lines, InkLineCompletion.add(lines, groups, costs, pools, LINKS, "杭州"::equals));
    }

    @Test public void longerWordEvidenceIsSeparateFromOrdinaryReserves() {
        InkLineContext.Pool edge = new InkLineContext.Pool(true), internal = new InkLineContext.Pool();
        edge.offer('北', 1.7);
        internal.offer('安', 5.1);
        assertEquals(0, internal.size());
        List<String> before = Arrays.asList("错京天岸门站", "第二项", "第三项");
        List<List<String>> visual = Arrays.asList(
                Arrays.asList("错", "东", "西"), Arrays.asList("京"), Arrays.asList("天"),
                Arrays.asList("岸", "按", "昂"), Arrays.asList("门"), Arrays.asList("站"));
        InkLineContext.Pool[] extra = {edge, null, null, internal, null, null};
        double[][] margins = {{0,.4,1}, null, null, {0,.4,.8}, null, null};
        Set<String> words = new HashSet<>(Arrays.asList("北京", "天安门站"));
        List<String> out = InkLineCompletion.add(before, visual, margins, extra, LINKS, words::contains);
        assertEquals("北京天安门站", out.remove(2));
        assertEquals(before, out);
        words.remove("天安门站");
        assertSame(before, InkLineCompletion.add(before, visual, margins, extra, LINKS, words::contains));
    }

    @Test public void longerPartitionNeedsUniqueDictionaryEvidence() {
        Set<String> words = new HashSet<>(Arrays.asList("今天", "明天", "雨天"));
        List<String> alternatives = Arrays.asList("今天雨天", "明天错天");
        assertEquals("今天雨天", InkLineCompletion.longer(alternatives, 4, LINKS, words::contains));
        assertNull(InkLineCompletion.longer(alternatives, 5, LINKS, words::contains));
        assertNull(InkLineCompletion.longer(alternatives, 4, LINKS, "今天"::equals));
        assertNull(InkLineCompletion.longer(Arrays.asList("今天雨天", "明天雨天"), 4, LINKS, words::contains));
    }
}
