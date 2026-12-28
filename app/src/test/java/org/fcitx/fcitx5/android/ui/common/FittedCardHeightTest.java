// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.common;

import static org.fcitx.fcitx5.android.ui.common.TabletRowsKt.fittedCardHeight;
import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import org.junit.Test;

public class FittedCardHeightTest {
    private static int[] rows(int count, int height) {
        int[] measured = new int[count];
        Arrays.fill(measured, height);
        return measured;
    }

    @Test public void standardRowsKeepTheirSpacingWhereThereIsRoom() {
        assertEquals(64, fittedCardHeight(480, 1f, rows(6, 48), 6));
        assertEquals(64, fittedCardHeight(600, 1f, rows(9, 48), 9));
    }

    @Test public void floatingOptionsShareRemainingHeightAndCollapseRestoresSpacing() {
        int[] measured = rows(13, 168);
        assertEquals(224, fittedCardHeight(1640, 3.5f, measured, 6));
        assertEquals(182, fittedCardHeight(1640, 3.5f, measured, 9));
        assertEquals(224, fittedCardHeight(1640, 3.5f, measured, 6));
    }

    @Test public void wrappedLabelsTakeOnlyTheirOwnExtraSpace() {
        int[] natural = {48, 80, 48, 72, 48, 48, 0, 0};
        assertEquals(56, fittedCardHeight(376, 1f, natural, 6));
        assertEquals(56, fittedCardHeight(376, 1f, natural, 6));
    }

    @Test public void overflowingPagesKeepReadableRowsAndAllowScrolling() {
        assertEquals(64, fittedCardHeight(400, 1f, rows(9, 48), 9));
        assertEquals(64, fittedCardHeight(520, 1f, rows(9, 85), 9));
        assertEquals(64, fittedCardHeight(520, 1f, null, 0));
    }

    @Test public void exactMinimumFitsWithoutClippingTheLastRow() {
        assertEquals(126, fittedCardHeight(1134, 2.625f, rows(9, 126), 9));
        assertEquals(168, fittedCardHeight(1133, 2.625f, rows(9, 126), 9));
    }
}
