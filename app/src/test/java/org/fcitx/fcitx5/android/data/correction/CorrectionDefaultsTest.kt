// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.correction

import org.fcitx.fcitx5.android.MemoryPreferences
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy as Policy
import org.junit.Assert.*
import org.junit.Test

class CorrectionDefaultsTest {
    private val off = Policy(false, false, 0, false)

    @Test fun freshInstallStaysOffAcrossUpgradeAndReset() {
        val prefs = MemoryPreferences().shared
        Policy.initialize(prefs) { true }
        assertEquals(off, Policy.resolve(prefs))
        assertEquals(0, prefs.getInt(Policy.CUSTOM, -1))
        Policy.initialize(prefs) { error("defaults are installed once") }
        assertEquals(off, Policy.resolve(prefs))
        prefs.edit().putBoolean(Policy.NEAR, true).apply()
        Policy.initialize(prefs) { true }
        assertEquals(off.copy(near = true), Policy.resolve(prefs))
        prefs.edit().also(Policy::reset).apply()
        assertEquals(off, Policy.resolve(prefs))
    }

    @Test fun upgradeKeepsImplicitDefaultsAndNineKeyOverride() {
        val prefs = MemoryPreferences().shared
        Policy.initialize(prefs) { false }
        assertEquals(Policy(), Policy.resolve(prefs))
        assertFalse(prefs.contains(Policy.MODE))
        assertEquals(0, Policy.resolve(prefs, legacyNineDisabled = true).mask)
    }

    @Test fun partiallyRestoredAndCustomSettingsWinEvenOnFirstInstall() {
        val prefs = MemoryPreferences(Policy.NEAR to false, Policy.MODE to 2, Policy.CUSTOM to 9).shared
        Policy.initialize(prefs) { true }
        assertEquals(Policy(false, true, 9, false), Policy.resolve(prefs))
    }

    @Test fun oldMasterIsConsumedWithoutLosingCustomPairs() {
        for (enabled in listOf(false, true)) {
            val p = MemoryPreferences("neighbor_correction" to enabled, Policy.CUSTOM to 7).shared
            Policy.initialize(p) { true }
            assertEquals(if (enabled) Policy() else off, Policy.resolve(p))
            assertEquals(7, p.getInt(Policy.CUSTOM, -1))
            assertFalse(p.contains("neighbor_correction"))
        }
    }

    @Test fun nativeCorrectionsAreOffBeforeFirstInputAndCanBeEnabledLater() {
        val p = MemoryPreferences().shared
        Policy.initialize(p) { true }
        val fuzzy = RawConfig("Fuzzy", arrayOf(RawConfig("Z_ZH", true), RawConfig("L_N", false),
            RawConfig("NG_GN", true), RawConfig("Correction", "QWERTY"), RawConfig("Inner", true)))
        val cfg = RawConfig(arrayOf(fuzzy))
        assertTrue(Policy.configure(p, cfg))
        assertEquals("False", fuzzy["Z_ZH"].value)
        assertEquals("False", fuzzy["NG_GN"].value)
        assertEquals("None", fuzzy["Correction"].value)
        assertEquals("True", fuzzy["Inner"].value)
        assertFalse(Policy.configure(p, cfg))
        p.edit().putInt(Policy.MODE, 1).putBoolean(Policy.NEAR, true).putBoolean(Policy.SPELL, true).apply()
        assertTrue(Policy.configure(p, cfg))
        assertEquals("True", fuzzy["Z_ZH"].value)
        assertEquals("False", fuzzy["L_N"].value)
        assertEquals("True", fuzzy["NG_GN"].value)
        assertEquals("QWERTY", fuzzy["Correction"].value)
    }
}
