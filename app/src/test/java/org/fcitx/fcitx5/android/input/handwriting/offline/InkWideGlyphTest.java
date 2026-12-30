// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class InkWideGlyphTest {
    private static List<float[][]> ink() {
        return asList(new float[][]{{0,0},{94,0},{0,100},{94,100}},
                new float[][]{{0,0},{80,80}},
                new float[][]{{76,0},{166,0},{76,90},{166,90}});
    }

    @Test public void unbalancedCutStaysUncutAndOrdinaryRecoveryIsUnchanged() {
        List<float[][]> wide = ink();
        assertNull(InkLineSegments.ends(wide));
        assertNull(InkLineSegments.recover(wide));
        assertArrayEquals(new int[]{3}, InkLineSegments.recoverOrWideGlyph(wide));
        wide.set(1, new float[][]{{20,35},{82,88},{20,88},{36,100}});
        assertArrayEquals(new int[]{2,3}, InkLineSegments.recoverOrWideGlyph(wide));
        wide.set(2, new float[][]{{76,0},{166,90}});
        assertNull(InkLineSegments.recoverOrWideGlyph(wide));
    }

    private static InkWideGlyph.View view(String leader, String path, double margin) {
        return new InkWideGlyph.View(asList(leader, "春", "青"), path, margin);
    }

    private static String choose(InkWideGlyph.View first, InkWideGlyph.View second, String manual) throws Exception {
        List<float[][]> strokes = ink();
        AtomicInteger calls = new AtomicInteger();
        String value = InkWideGlyph.recover(new InkLayout.Line(strokes), manual, part -> {
            if (calls.incrementAndGet() == 1) return first;
            assertEquals(125, part.get(2)[1][0], .001);
            assertEquals(90, part.get(2)[2][1], .001);
            return second;
        });
        assertEquals(2, calls.get());
        assertEquals(166, strokes.get(2)[1][0], .001);
        return value;
    }

    @Test public void bothWidthsAndBothTrajectoryLeadersMustAgree() throws Exception {
        InkWideGlyph.View first = view("天", "天", .35);
        assertEquals("天", choose(first, view("天", "天", 1), null));
        assertNull(choose(first, view("天", "天", .2), null));
        assertNull(choose(first, view("天", "云", 1), null));
        assertNull(choose(first, view("云", "云", 1), null));
        assertNull(choose(view("天", "天", .15), view("天", "天", 1), null));
    }

    @Test public void rasterHintAloneNeverSuppliesAnUnconfirmedGlyph() throws Exception {
        InkWideGlyph.View first = view("天", "日", 2);
        assertEquals("春", choose(first, view("春", "日", .6), "春"));
        assertNull(choose(first, view("春", "日", .1), "春"));
        assertNull(choose(first, view("青", "日", 1), "青"));
        assertNull(choose(first, view("云", "日", 1), "春"));
    }

    @Test(expected = CancellationException.class)
    public void interruptionDoesNotTurnIntoAnUnverifiedResult() throws Exception {
        InkWideGlyph.recover(new InkLayout.Line(ink()), null, part -> { throw new CancellationException(); });
    }
}
