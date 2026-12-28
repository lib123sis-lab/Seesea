// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutProfiles
import org.junit.Assert.*
import org.junit.Test

class FloatingLayoutProfilesTest {
    private val portrait = FloatingLayoutProfiles.Scope(FloatingLayoutProfiles.Mode.FLOATING, FloatingLayoutProfiles.Orientation.PORTRAIT)
    private val landscape = FloatingLayoutProfiles.Scope(FloatingLayoutProfiles.Mode.FLOATING, FloatingLayoutProfiles.Orientation.LANDSCAPE)
    private val windowed = FloatingLayoutProfiles.Scope(FloatingLayoutProfiles.Mode.FLOATING_WINDOWED, FloatingLayoutProfiles.Orientation.PORTRAIT)
    private val legacy = mapOf("position-x" to .25f, "position-y" to .8f, "width-dp" to 540, "keys-height-dp" to 300)

    @Test fun lockingPopulatesOnlyMissingDimensionsAndKeepsPosition() {
        val initial = FloatingLayoutProfiles.Snapshot(.1f, .7f)
        val locked = FloatingLayoutProfiles.lockMeasuredSize(initial, 320, 217)
        assertEquals(initial.copy(widthDp = 320, keysHeightDp = 217), locked)
        assertEquals(locked, FloatingLayoutProfiles.lockMeasuredSize(locked, 280, 132))
        assertEquals(locked, FloatingLayoutProfiles.lockMeasuredSize(locked.copy(widthDp = 0), 320, 180))
        assertEquals(locked, FloatingLayoutProfiles.lockMeasuredSize(locked.copy(keysHeightDp = 0), 288, 217))
        assertEquals(initial, FloatingLayoutProfiles.lockMeasuredSize(initial, 180, 90))
        val saved = FloatingLayoutProfiles.updates(portrait, locked)
        assertEquals(locked, FloatingLayoutProfiles.load(saved, portrait))
        assertEquals(FloatingLayoutProfiles.Snapshot(), FloatingLayoutProfiles.load(saved, landscape))
    }

    @Test fun oldSettingsRemainReadableWithoutBeingModified() {
        val snapshot = FloatingLayoutProfiles.load(legacy, portrait)
        assertEquals(FloatingLayoutProfiles.Snapshot(.25f, .8f, 540, 300), snapshot)
        assertEquals(snapshot, FloatingLayoutProfiles.load(legacy, landscape))
        assertEquals(4, legacy.size)
    }

    @Test fun savedProfilesRemainIndependentAndUseLegacyOnlyAsInitialFallback() {
        val p = FloatingLayoutProfiles.Snapshot(.1f,.2f,400,200)
        val l = FloatingLayoutProfiles.Snapshot(.7f,.9f,650,350)
        val w = FloatingLayoutProfiles.Snapshot(.3f,.6f,320,180)
        val all = legacy + FloatingLayoutProfiles.updates(portrait,p) + FloatingLayoutProfiles.updates(landscape,l) + FloatingLayoutProfiles.updates(windowed,w)
        assertEquals(p, FloatingLayoutProfiles.load(all,portrait))
        assertEquals(l, FloatingLayoutProfiles.load(all,landscape))
        assertEquals(w, FloatingLayoutProfiles.load(all,windowed))
        assertEquals(540, all["width-dp"])
    }

    @Test fun malformedStoredValuesAreClampedOrDefaulted() {
        val key = FloatingLayoutProfiles.prefix(portrait)
        val broken = legacy + mapOf(key+"present" to true, key+"position-x" to Float.NaN,
            key+"position-y" to 3f, key+"width-dp" to -5, key+"keys-height-dp" to "bad")
        assertEquals(FloatingLayoutProfiles.Snapshot(.5f,1f,0,0), FloatingLayoutProfiles.load(broken,portrait))
    }
}
