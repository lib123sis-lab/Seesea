// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

import static org.junit.Assert.*;

public class SequenceConfirmationTest {
    private static SequenceDecoder.Candidate choice(String text, double score) {
        return new SequenceDecoder.Candidate(text, Math.log(score) * text.codePointCount(0, text.length()));
    }

    private static SequenceDecoder.Result choices(SequenceDecoder.Candidate... choices) {
        return new SequenceDecoder.Result(Arrays.asList(choices));
    }

    @Test public void cannotConfirmEvenWithPerfectSecondView() {
        assertFalse(TextRecognitionPolicy.needsConfirmation(choices(), false));
        SequenceDecoder.Result weak = choices(choice("春天", .21), choice("秋天", .19));
        assertFalse(TextRecognitionPolicy.needsConfirmation(weak, false));
        assertTrue(TextRecognitionPolicy.confirm(weak, choices(choice("春天", 1)), false).isEmpty());
        assertEquals(2, TextRecognitionPolicy.manual(weak).size());
        SequenceDecoder.Result moderate = choices(choice("春天", .38));
        assertTrue(TextRecognitionPolicy.needsConfirmation(moderate, false));
        assertFalse(TextRecognitionPolicy.needsConfirmation(moderate, true));
        assertFalse(TextRecognitionPolicy.needsConfirmation(choices(choice("心", .54)), false));
        assertTrue(TextRecognitionPolicy.needsConfirmation(choices(choice("心", .56)), true));
    }

    @Test public void keepSupportedRunsAndNonBmpText() {
        SequenceDecoder.Result good = choices(choice("𠀀天", .56));
        assertTrue(TextRecognitionPolicy.needsConfirmation(good, true));
        assertEquals(1, TextRecognitionPolicy.confirm(good, good, true).size());
        String[] abc = {"", "天", "大"};
        assertTrue(SequenceDecoder.decode(new float[][]{{1,0,0}}, abc, true).candidates.isEmpty());
        assertEquals("天大", SequenceDecoder.decode(new float[][]{{0,1,0},{0,0,1}}, abc, true)
                .candidates.get(0).text);
    }

    @Test(expected = IllegalArgumentException.class)
    public void validateAllFramesEvenWithoutSupportedRuns() {
        SequenceDecoder.decode(new float[][]{{1,0},{1,Float.NaN}}, new String[]{"", "字"}, true);
    }
}
