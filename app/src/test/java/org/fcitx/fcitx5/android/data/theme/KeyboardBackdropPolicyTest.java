// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

import org.junit.Test;
import static org.junit.Assert.*;

public class KeyboardBackdropPolicyTest {
    @Test public void blurRequiresEveryLifecycleAndCapabilityCondition() {
        assertTrue(KeyboardBackdropPolicy.active(31, true, true, true, true, true, true));
        assertFalse(KeyboardBackdropPolicy.active(30, true, true, true, true, true, true));
        assertFalse(KeyboardBackdropPolicy.active(31, false, true, true, true, true, true));
        assertFalse(KeyboardBackdropPolicy.active(31, true, false, true, true, true, true));
        assertFalse(KeyboardBackdropPolicy.active(31, true, true, false, true, true, true));
        assertFalse(KeyboardBackdropPolicy.active(31, true, true, true, false, true, true));
        assertFalse(KeyboardBackdropPolicy.active(31, true, true, true, true, false, true));
        assertFalse(KeyboardBackdropPolicy.active(31, true, true, true, true, true, false));
    }
    @Test public void strongerBackdropShowsOnlyBehindOpaqueBorderedDirectKeys() {
        assertEquals(192, KeyboardBackdropPolicy.surfaceAlpha(true, true, 255, 255, 255));
        assertEquals(232, KeyboardBackdropPolicy.surfaceAlpha(false, true, 255, 255, 255));
        assertEquals(232, KeyboardBackdropPolicy.surfaceAlpha(true, false, 255, 255, 255));
        assertEquals(232, KeyboardBackdropPolicy.surfaceAlpha(true, true, 254, 255, 255));
        assertEquals(232, KeyboardBackdropPolicy.surfaceAlpha(true, true, 255, 0, 255));
        assertEquals(232, KeyboardBackdropPolicy.surfaceAlpha(true, true, 255, 255, 0));
    }
}
