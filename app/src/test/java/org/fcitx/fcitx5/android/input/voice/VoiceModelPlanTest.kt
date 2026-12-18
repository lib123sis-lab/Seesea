/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceModelPlanTest {

    @Test
    fun legacyDialectsNormalizeToChinese() {
        assertEquals("cn", VoiceModelPlan.normalized("wu"))
        assertEquals("cn", VoiceModelPlan.normalized("mixed"))
        assertEquals("en", VoiceModelPlan.normalized("en"))
    }

    @Test
    fun readyOnlyNeedsThePrimaryModel() {
        assertTrue(VoiceModelPlan.ready("cn", hasPrimary = true))
        assertTrue(VoiceModelPlan.ready("en", hasPrimary = true))
        assertFalse(VoiceModelPlan.ready("cn", hasPrimary = false))
    }

    @Test
    fun spokenLanguageKeepsDetectedTagOnlyWhenUseful() {
        assertEquals("en", VoiceModelPlan.spokenLanguage("cn", "en"))
        assertEquals("cn", VoiceModelPlan.spokenLanguage("cn", "cn"))
        assertEquals("en", VoiceModelPlan.spokenLanguage("en", "en"))
        assertEquals("cn", VoiceModelPlan.spokenLanguage("cn", ""))
    }
}