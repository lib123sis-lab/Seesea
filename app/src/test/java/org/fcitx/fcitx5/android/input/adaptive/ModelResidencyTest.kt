// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.core.runtime.ModelResidency

import org.fcitx.fcitx5.android.core.runtime.ModelResidency.Kind
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ModelResidencyTest {
    @Test fun delayedTranslationBindCannotDisplaceAnotherModel() {
        ModelResidency.pressure(100)
        assertNull(ModelResidency.reservePrewarm(Kind.TRANSLATION, 30_099) {})
        var stopped = 0
        val pending = ModelResidency.reservePrewarm(Kind.TRANSLATION, 30_100) { stopped++ }
        assertTrue(ModelResidency.allows(pending))
        val voice = ModelResidency.enter(Kind.VOICE) {}
        assertFalse(ModelResidency.allows(pending))
        assertEquals(1, stopped)
        assertNull(ModelResidency.reservePrewarm(Kind.TRANSLATION, 40_000) {})
        assertTrue(ModelResidency.allows(voice))
        ModelResidency.enter(Kind.HANDWRITING) {}
        assertNull(ModelResidency.reservePrewarm(Kind.TRANSLATION, 50_000) {})
    }

    @Test fun repeatedMemoryPressureExtendsCooldown() {
        assertFalse(ModelResidency.underPressure(20)) // window hidden
        assertTrue(ModelResidency.underPressure(10))
        assertTrue(ModelResidency.underPressure(80))
        ModelResidency.pressure(5000)
        assertFalse(ModelResidency.mayPrewarm(34999))
        ModelResidency.pressure(30000)
        assertFalse(ModelResidency.mayPrewarm(35000))
        assertTrue(ModelResidency.mayPrewarm(60000))
    }

    @Test fun editorHideRetainsOnlyEligibleVoiceSession() {
        var evictions = 0
        ModelResidency.enter(Kind.VOICE) { evictions++ }
        ModelResidency.editorIdle(true)
        assertEquals(0, evictions)
        ModelResidency.editorIdle(false)
        assertEquals(1, evictions)
        ModelResidency.enter(Kind.VOICE) { evictions++ }
        ModelResidency.enter(Kind.TRANSLATION) { evictions++ }
        assertEquals(2, evictions)
        ModelResidency.editorIdle(true)
        assertEquals(3, evictions)
    }

    @Test fun keepEditorHeadroom() {
        val mib = 1024L * 1024
        assertTrue(ModelResidency.tightBudget(700 * mib, 250 * mib))
        assertFalse(ModelResidency.tightBudget(900 * mib, 250 * mib))
        assertFalse(ModelResidency.tightBudget(0, 0))
    }

    @Test fun constrainedModelsAreNeverKeptWarm() {
        for (kind in Kind.entries) {
            assertEquals(0L, ModelResidency.keepWarmMs(kind, true))
            assertTrue(ModelResidency.keepWarmMs(kind, false) in 1L..30_000L)
        }
    }

    @Test fun staleVoiceCompletionCannotRepopulateTheCacheAfterSwitchingBack() {
        val first = ModelResidency.enter(Kind.VOICE) {}
        ModelResidency.enter(Kind.TRANSLATION) {}
        val second = ModelResidency.enter(Kind.VOICE) {}
        assertFalse(ModelResidency.allows(first))
        assertTrue(ModelResidency.allows(second))
        ModelResidency.trim()
        assertFalse(ModelResidency.allows(second))
    }

    @After fun reset() = ModelResidency.trim()

    @Test fun switchingDropsOnlyThePriorIdleOwner() {
        val events = mutableListOf<String>()
        val dropInk: () -> Unit = { events.add("ink") }
        ModelResidency.enter(Kind.VOICE) { events.add("voice") }
        ModelResidency.enter(Kind.VOICE) { events.add("voice") }
        assertTrue(events.isEmpty())
        ModelResidency.enter(Kind.HANDWRITING, dropInk)
        assertFalse(ModelResidency.allows(Kind.VOICE))
        ModelResidency.enter(Kind.TRANSLATION) { events.add("translation") }
        ModelResidency.forget(dropInk)
        assertTrue(ModelResidency.allows(Kind.TRANSLATION))
        ModelResidency.trim()
        ModelResidency.trim()
        assertEquals(listOf("voice", "ink", "translation"), events)
        assertFalse(ModelResidency.allows(Kind.TRANSLATION))
    }

    @Test fun staleCloseDoesNotUnregisterReplacement() {
        val first: () -> Unit = { fail("old client") }
        var count = 0
        ModelResidency.enter(Kind.TRANSLATION, first)
        ModelResidency.enter(Kind.TRANSLATION) { count++ }
        ModelResidency.forget(first)
        ModelResidency.trim()
        assertEquals(1, count)
    }
}
