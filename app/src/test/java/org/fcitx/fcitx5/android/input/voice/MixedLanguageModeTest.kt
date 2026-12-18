/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MixedLanguageModeTest {
    @Test
    fun chineseKeepsEnglishCompanion() {
        assertEquals(setOf("en"), MixedLanguageMode.plan("cn").companions)
    }

    @Test
    fun mixedIsChinesePrimaryWithEnglishCompanion() {
        val plan = MixedLanguageMode.plan("mixed")
        assertEquals("cn", plan.primary)
        assertEquals(setOf("en"), plan.companions)
        assertTrue(MixedLanguageMode.isMixed("mixed"))
    }

    @Test
    fun autoTreatsAsMixed() {
        assertTrue(MixedLanguageMode.isMixed("auto"))
        assertEquals("cn", MixedLanguageMode.plan("auto").primary)
    }

    @Test
    fun englishHasNoCompanion() {
        val plan = MixedLanguageMode.plan("en")
        assertEquals("en", plan.primary)
        assertTrue(plan.companions.isEmpty())
        assertFalse(MixedLanguageMode.isMixed("en"))
    }
}
