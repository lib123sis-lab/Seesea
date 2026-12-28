// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.correction

import org.fcitx.fcitx5.android.MemoryPreferences
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy as Policy
import org.junit.Assert.*
import org.junit.Test

class CorrectionDefaultsTest {
    private val off = Policy(false, false, 0, false)

    @Test fun freshInstallUsesSmartModeAndResetRestoresIt() {
        val p = MemoryPreferences().shared
        Policy.initialize(p) { true }
        assertEquals(Policy(), Policy.resolve(p))
        assertEquals(1, p.getInt(Policy.MODE, -1))
        assertEquals(Policy.ALL, p.getInt(Policy.CUSTOM, -1))
        p.edit().putBoolean(Policy.NEAR, false).apply()
        Policy.initialize(p) { error("defaults are installed once") }
        assertEquals(Policy(near = false), Policy.resolve(p))
        p.edit().also(Policy::reset).apply()
        assertEquals(Policy(), Policy.resolve(p))
    }

    @Test fun installedDefaultsAndManualChoicesSurvive() {
        for (mode in 0..2) {
            val p = MemoryPreferences("correction_defaults_v2" to true, Policy.MODE to mode,
                Policy.NEAR to false, Policy.SPELL to (mode == 2), Policy.CUSTOM to 7).shared
            val before = p.all.toMap()
            Policy.initialize(p) { error("existing installation") }
            assertEquals(before, p.all)
        }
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

    @Test fun nativeCorrectionsFollowSmartThenOffThenSmart() {
        val p = MemoryPreferences().shared
        Policy.initialize(p) { true }
        val fuzzy = RawConfig("Fuzzy", arrayOf(RawConfig("Z_ZH", true), RawConfig("L_N", false),
            RawConfig("NG_GN", true), RawConfig("Correction", "QWERTY"), RawConfig("Inner", true)))
        val cfg = RawConfig(arrayOf(fuzzy))
        assertFalse(Policy.configure(p,cfg))
        assertTrue(Policy.resolve(p).automatic)
        p.edit().putInt(Policy.MODE, 0).putBoolean(Policy.NEAR, false).putBoolean(Policy.SPELL, false).apply()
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
