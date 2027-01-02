// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import org.junit.Test;
import static org.junit.Assert.*;

public class SingleGlyphForwardTest {
    private static final String[] LABELS = {"", "语", "。"};

    @Test public void repeatedGlyphsSeparatedByBlankDoNotBecomeOneGlyph() {
        float[] glyph = {0, 1, 0}, blank = {1, 0, 0};
        SingleGlyphDecoder.Result split = SingleGlyphDecoder.decode(
                new float[][]{glyph, blank, glyph}, LABELS, true);
        assertEquals(0, split.singleGlyphProbability, 0);
        assertTrue(split.candidates.isEmpty());
        SingleGlyphDecoder.Result joined = SingleGlyphDecoder.decode(
                new float[][]{blank, glyph, glyph, blank}, LABELS, true);
        assertEquals(1, joined.hanOnly.singleGlyphProbability, 0);
        assertEquals("语", joined.candidates.get(0).text);
    }

    @Test public void blankAndHanMassRemainIndependentOfPunctuation() {
        float[][] frames = {{.5f, .25f, .25f}, {.25f, .5f, .25f}};
        SingleGlyphDecoder.Result result = SingleGlyphDecoder.decode(frames, LABELS, true);
        // Leading blank, trailing blank, or two adjacent copies of the same label.
        double han = .5 * .5 + .25 * .25 + .25 * .5;
        double mark = .5 * .25 + .25 * .25 + .25 * .25;
        assertEquals(.125, result.blankProbability, 1e-12);
        assertEquals(han + mark, result.singleGlyphProbability, 1e-12);
        assertEquals(han, result.hanOnly.singleGlyphProbability, 1e-12);
        assertEquals(mark, result.candidates.get(1).probability, 1e-12);
    }
}
