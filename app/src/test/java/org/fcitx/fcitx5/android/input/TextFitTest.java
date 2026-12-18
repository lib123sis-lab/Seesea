// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class TextFitTest {
    @Test public void fittingTextKeepsItsSize() {
        assertEquals(1f, TextFit.proportional(40, 30, 80, 60), .0001f);
    }
    @Test public void wideAndTallTextFitsBothDimensions() {
        assertEquals(.5f, TextFit.proportional(100, 30, 50, 60), .0001f);
        assertEquals(.5f, TextFit.proportional(30, 100, 60, 50), .0001f);
        assertEquals(.25f, TextFit.proportional(100, 200, 50, 50), .0001f);
    }
    @Test public void emptyAndZeroSizedAreasAreSafe() {
        assertEquals(1f, TextFit.proportional(0, 0, 50, 50), .0001f);
        assertEquals(0f, TextFit.proportional(20, 20, 0, 50), .0001f);
        assertEquals(0f, TextFit.proportional(20, 20, 50, -1), .0001f);
        assertEquals(0f, TextFit.proportional(Float.NaN, 20, 50, 50), .0001f);
    }
}
