// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureFlagRegistryTest {

    @Test
    fun defaultsComeFromTheFlagTable() {
        val registry = FeatureFlagRegistry()
        assertTrue(registry.isEnabled(FeatureFlagRegistry.Flag.VOICE_WAVEFORM))
        assertFalse(registry.isEnabled(FeatureFlagRegistry.Flag.SECURE_PAIRING_WINDOWS))
    }

    @Test
    fun overridesStickPerFlag() {
        val registry = FeatureFlagRegistry()
        registry.set(FeatureFlagRegistry.Flag.SECURE_PAIRING_WINDOWS, true)
        assertTrue(registry.isEnabled(FeatureFlagRegistry.Flag.SECURE_PAIRING_WINDOWS))
        registry.set(FeatureFlagRegistry.Flag.SECURE_PAIRING_WINDOWS, false)
        assertFalse(registry.isEnabled(FeatureFlagRegistry.Flag.SECURE_PAIRING_WINDOWS))
    }

    @Test
    fun snapshotCoversEveryFlag() {
        val registry = FeatureFlagRegistry()
        assertEquals(FeatureFlagRegistry.Flag.entries.size, registry.snapshot().size)
    }
}