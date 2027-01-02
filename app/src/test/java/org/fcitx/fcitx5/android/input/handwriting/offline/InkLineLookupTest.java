// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToDoubleBiFunction;
import org.junit.Test;
import static org.junit.Assert.*;

public class InkLineLookupTest {
    @Test public void repeatsShareOneLookupOnlyWithinOneReading() {
        AtomicInteger calls = new AtomicInteger();
        ToDoubleBiFunction<String, String> lookup = (a, b) -> calls.incrementAndGet() - 1;
        ToDoubleBiFunction<String, String> first = InkLineContext.cached(lookup);
        assertEquals(0, first.applyAsDouble("小", "雨"), 0);
        assertEquals(0, first.applyAsDouble(new String("小"), new String("雨")), 0);
        assertEquals(1, first.applyAsDouble("雨", "小"), 0);
        assertEquals(2, InkLineContext.cached(lookup).applyAsDouble("小", "雨"), 0);
        assertNull(InkLineContext.cached(null));
    }

    @Test public void evenHashCollisionsCannotAliasDifferentWords() {
        assertEquals("Aa".hashCode(), "BB".hashCode());
        ToDoubleBiFunction<String, String> lookup = InkLineContext.cached((a, b) ->
                a.equals("Aa") ? .001 : Double.NaN);
        assertEquals(.001, lookup.applyAsDouble("Aa", "文"), 0);
        assertTrue(Double.isNaN(lookup.applyAsDouble("BB", "文")));
        assertEquals(.001, lookup.applyAsDouble("Aa", "文"), 0);
    }
}
