package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.junit.Assert.*
import org.junit.Test

/** Exercises real Android View accessibility actions without enabling a system service. */
class CandidateLongPressAccessibilityTest {
    @Test fun actionIsSingleShotAndRebindingInvalidatesOldCandidate() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = CustomGestureView(InstrumentationRegistry.getInstrumentation().targetContext)
            var clicks = 0
            val actions = mutableListOf<String>()
            view.setOnClickListener { clicks++ }
            var valid = true
            CandidateLongPressAccessibility.bind(view, { valid }) { actions += "old" }
            val id = AccessibilityNodeInfo.ACTION_LONG_CLICK
            assertTrue(view.createAccessibilityNodeInfo().actionList.any { it.id == id })
            assertFalse("accessibility must not enable the touch long-press timer", view.longPressEnabled)
            assertTrue(view.performAccessibilityAction(id, null))
            assertEquals(listOf("old"), actions)
            assertEquals(0, clicks)
            valid = false
            assertFalse(view.performAccessibilityAction(id, null))
            CandidateLongPressAccessibility.bind(view, { true }) { actions += "new" }
            assertTrue(view.performAccessibilityAction(id, null))
            assertEquals(listOf("old", "new"), actions)
            assertFalse(view.longPressEnabled)
            assertTrue(view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
            assertEquals(1, clicks)
            assertEquals(listOf("old", "new"), actions)
            CandidateLongPressAccessibility.clear(view)
            assertFalse(view.createAccessibilityNodeInfo().actionList.any { it.id == id })
            assertFalse(view.performAccessibilityAction(id, null))
        }
    }
}
