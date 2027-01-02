// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;

public class InkCodePointsTest {
    @Test public void preservesCodePointsAndUnpairedSurrogates() {
        assertArrayEquals(new int[0], InkCodePoints.of(""));
        assertArrayEquals(new int[]{0x4e00, 0x20000, 0x1f600, 0x41},
                InkCodePoints.of("一\uD840\uDC00\uD83D\uDE00A"));
        assertArrayEquals(new int[]{0xdc00, 0x61, 0xd800}, InkCodePoints.of("\uDC00a\uD800"));
    }
}
