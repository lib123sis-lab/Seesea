// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard;

import org.junit.Test;
import static org.junit.Assert.*;

public class ClipboardSceneryPolicyTest {
    @Test public void animationRequiresEveryLifecycleAndEnergyGate() {
        assertTrue(ClipboardSceneryPolicy.canAnimate(true,true,true,true,true,true,true,true,false));
        assertFalse(ClipboardSceneryPolicy.canAnimate(false,true,true,true,true,true,true,true,false));
        assertFalse(ClipboardSceneryPolicy.canAnimate(true,false,true,true,true,true,true,true,false));
        assertFalse(ClipboardSceneryPolicy.canAnimate(true,true,false,true,true,true,true,true,false));
        assertFalse(ClipboardSceneryPolicy.canAnimate(true,true,true,false,true,true,true,true,false));
        assertFalse(ClipboardSceneryPolicy.canAnimate(true,true,true,true,false,true,true,true,false));
        assertFalse(ClipboardSceneryPolicy.canAnimate(true,true,true,true,true,false,true,true,false));
        assertFalse(ClipboardSceneryPolicy.canAnimate(true,true,true,true,true,true,false,true,false));
        assertFalse(ClipboardSceneryPolicy.canAnimate(true,true,true,true,true,true,true,false,false));
        assertFalse(ClipboardSceneryPolicy.canAnimate(true,true,true,true,true,true,true,true,true));
    }

    @Test public void sceneryNeverConsumesMoreThanAQuarterOfThePanel() {
        assertEquals(0, ClipboardSceneryPolicy.headerHeight(240, 56, false));
        assertEquals(0, ClipboardSceneryPolicy.headerHeight(0, 56, true));
        assertEquals(20, ClipboardSceneryPolicy.headerHeight(80, 56, true));
        assertEquals(56, ClipboardSceneryPolicy.headerHeight(400, 56, true));
    }
}
