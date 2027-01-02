// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.data.keyboard.FloatingLayoutProfiles
import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

/** Uses a dedicated preference file; does not read or modify the user's keyboard settings. */
class FloatingLayoutPreferencesInstrumentedTest {
    @Test fun legacyFallbackAndIndependentOrientationSnapshots() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "floating-profile-test-${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            prefs.edit().putFloat("position-x", .2f).putFloat("position-y", .8f)
                .putInt("width-dp", 420).putInt("keys-height-dp", 230).commit()
            val store = FloatingLayoutPreferences(prefs)
            val portrait = FloatingLayoutProfiles.Scope(FloatingLayoutProfiles.Mode.FLOATING, FloatingLayoutProfiles.Orientation.PORTRAIT)
            val landscape = FloatingLayoutProfiles.Scope(FloatingLayoutProfiles.Mode.FLOATING, FloatingLayoutProfiles.Orientation.LANDSCAPE)
            val old = FloatingLayoutProfiles.Snapshot(.2f, .8f, 420, 230)
            val savedPortrait = FloatingLayoutProfiles.Snapshot(.3f, .4f, 360, 210)
            val savedLandscape = FloatingLayoutProfiles.Snapshot(.6f, .7f, 600, 270)
            assertEquals(old, store.load(portrait))
            store.save(portrait, savedPortrait)
            assertEquals(old, store.load(landscape))
            store.save(landscape, savedLandscape)
            val reopened = FloatingLayoutPreferences(context.getSharedPreferences(name, Context.MODE_PRIVATE))
            assertEquals(savedPortrait, reopened.load(portrait))
            assertEquals(savedLandscape, reopened.load(landscape))
            assertEquals(420, prefs.getInt("width-dp", 0))
        } finally {
            prefs.edit().clear().commit()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                context.deleteSharedPreferences(name)
            }
        }
    }
}
