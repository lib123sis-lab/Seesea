// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme;

import org.fcitx.fcitx5.android.data.theme.GalleryCrop;
import static org.junit.Assert.*;
import org.junit.Test;

public class GalleryCropTest {
    @Test public void coversBothAxesAfterResize() {
        for (String name : new String[]{"Everest", "Qiantang", "Putuo", "Academy", "Guilin", "Erhai", "Hangzhou", "Seine", "Thames", "Hutiaoxia", "Jinhua", "Haizi", "Hesse", "Paris"}) {
            for (int w : new int[]{88, 144, 320, 1024}) {
                for (int h : new int[]{80, 144, 240, 480}) {
                    GalleryCrop c = GalleryCrop.forPhoto(name, 960, 720, w, h);
                    assertTrue(c.left <= 0 && c.top <= 0);
                    assertTrue(c.left + 960 * c.scale >= w - .001);
                    assertTrue(c.top + 720 * c.scale >= h - .001);
                }
            }
        }
    }

    @Test public void riverWaterRemainsVisibleInLandscape() {
        for (String name : new String[]{"Seine", "Thames"}) {
            GalleryCrop c = GalleryCrop.forPhoto(name, 1440, 720, 1440, 360);
            assertTrue(c.top + 600 * c.scale < 360);
        }
    }

    @Test public void shallowDeckRetainsWaterBelowTheSunAndInTheGorge() {
        for (int h : new int[]{160, 240, 360, 480}) {
            GalleryCrop sunset = GalleryCrop.forPhoto("Putuo", 1440, 1080, 1440, h);
            assertTrue(sunset.top + 1080 * .63f * sunset.scale <= 2 * h / 3f + .01f);
            GalleryCrop gorge = GalleryCrop.forPhoto("Hutiaoxia", 1440, 810, 1440, h);
            assertTrue(gorge.top + 810 * .82f * gorge.scale <= 2 * h / 3f + .01f);
        }
        GalleryCrop portrait = GalleryCrop.forPhoto("Putuo", 1440, 1080, 1080, 900);
        assertEquals(0f, portrait.top, .01f);
    }

    @Test public void peakRemainsVisibleInWideCover() {
        GalleryCrop c = GalleryCrop.forPhoto("Everest", 960, 720, 360, 120);
        assertTrue(c.top + 61 * c.scale > 0);
        assertTrue(c.top + 61 * c.scale < 120);
        assertNull(GalleryCrop.forPhoto("Everest", 0, 0, 360, 120));
    }
}
