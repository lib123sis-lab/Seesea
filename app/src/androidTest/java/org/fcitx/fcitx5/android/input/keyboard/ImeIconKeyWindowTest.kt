package org.fcitx.fcitx5.android.input.keyboard

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Read-only IME node audit; runs only in the dedicated visible synthetic editor. */
class ImeIconKeyWindowTest {
    @Test fun optInTalkBackSwipesMoveAndRestoreKeyboardFocus() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue("requires ime_talkback_fixture=1",
            InstrumentationRegistry.getArguments().getString("ime_talkback_fixture") == "1")
        val context = instrumentation.targetContext
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        assertTrue("Google TalkBack must be enabled for this opt-in run",
            enabled.orEmpty().split(':').any { it == "com.google.android.marvin.talkback/.TalkBackService" ||
                it == "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService" })
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val info = automation.serviceInfo
        val previousFlags = info.flags
        try {
            info.flags = previousFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            automation.serviceInfo = info
            fun checkFixtureFocus() {
                assertTrue("The synthetic fixture must own application focus", automation.windows.any { window ->
                    window.type == AccessibilityWindowInfo.TYPE_APPLICATION && window.isFocused &&
                        window.root?.packageName?.toString() == "org.fcitx.v058fixture"
                })
            }
            val target = context.packageName
            val deadline = SystemClock.uptimeMillis() + 15_000L
            var ime: AccessibilityWindowInfo? = null
            while (ime == null && SystemClock.uptimeMillis() < deadline) {
                checkFixtureFocus()
                ime = automation.windows.firstOrNull { window ->
                    window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                        window.root?.packageName?.toString() == target
                }
                if (ime == null) SystemClock.sleep(150)
            }
            val window = requireNotNull(ime) { "Target IME window unavailable" }
            val anchor = requireNotNull(window.root)
                .findAccessibilityNodeInfosByViewId("$target:id/button_backspace").first()
            val anchorId = anchor.viewIdResourceName
            val anchorLabel = anchor.contentDescription?.toString()
            assertFalse("Backspace requires a spoken label", anchorLabel.isNullOrBlank())
            fun focused(): AccessibilityNodeInfo? = automation.windows
                .firstOrNull { it.id == window.id }?.root?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            if (focused()?.viewIdResourceName != anchorId) {
                automation.executeAndWaitForEvent({
                    assertTrue(anchor.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS))
                }, { event ->
                    event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED &&
                        event.windowId == window.id && event.source?.viewIdResourceName == anchorId
                }, 4_000).recycle()
            }
            assertEquals(anchorId, focused()?.viewIdResourceName)
            val bounds = Rect().also(window::getBoundsInScreen)
            val keyBounds = Rect().also(anchor::getBoundsInScreen)
            fun swipe(right: Boolean, expectedAnchor: Boolean): String {
                checkFixtureFocus()
                val event = automation.executeAndWaitForEvent({
                    val startX = bounds.left + bounds.width() * if (right) 0.35f else 0.65f
                    val endX = bounds.left + bounds.width() * if (right) 0.65f else 0.35f
                    val y = keyBounds.exactCenterY()
                    val startTime = SystemClock.uptimeMillis()
                    for (step in 0..8) {
                        val action = when (step) {
                            0 -> MotionEvent.ACTION_DOWN
                            8 -> MotionEvent.ACTION_UP
                            else -> MotionEvent.ACTION_MOVE
                        }
                        val motion = MotionEvent.obtain(startTime, SystemClock.uptimeMillis(), action,
                            startX + (endX - startX) * step / 8, y, 0)
                        motion.source = InputDevice.SOURCE_TOUCHSCREEN
                        try {
                            assertTrue("TalkBack gesture injection failed", automation.injectInputEvent(motion, true))
                        } finally {
                            motion.recycle()
                        }
                        if (step < 8) SystemClock.sleep(24)
                    }
                }, { candidate ->
                    candidate.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED &&
                        candidate.packageName?.toString() == target && candidate.windowId == window.id &&
                        candidate.source?.let { (it.viewIdResourceName == anchorId) == expectedAnchor } == true
                }, 5_000)
                return try {
                    val source = requireNotNull(event.source)
                    val label = (source.contentDescription ?: source.text)?.toString().orEmpty()
                    assertTrue("The focused keyboard node requires a label", label.isNotBlank())
                    label
                } finally {
                    event.recycle()
                }
            }
            val next = swipe(right = true, expectedAnchor = false)
            val previous = swipe(right = false, expectedAnchor = true)
            assertEquals(anchorLabel, previous)
            assertEquals(anchorId, focused()?.viewIdResourceName)
            checkFixtureFocus()
            instrumentation.sendStatus(0, Bundle().apply {
                putString("talkbackKeyboardFocus", "$anchorLabel → $next → $previous")
            })
        } finally {
            info.flags = previousFlags
            automation.serviceInfo = info
        }
    }

    @Test fun optInFixtureReportsLabeledClickableKeys() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("requires ime_accessibility_fixture=1", args.getString("ime_accessibility_fixture") == "1")
        assumeTrue("non-suppressing automation requires API 24", Build.VERSION.SDK_INT >= 24)
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val info = automation.serviceInfo
        val previousFlags = info.flags
        try {
            info.flags = previousFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            automation.serviceInfo = info
            fun fixtureIsFocused(): Boolean = automation.windows.any { window ->
                window.type == AccessibilityWindowInfo.TYPE_APPLICATION && window.isFocused &&
                    window.root?.packageName?.toString() == "org.fcitx.v058fixture"
            }
            assumeTrue("synthetic fixture must be the focused application", fixtureIsFocused())
            val targetPackage = instrumentation.targetContext.packageName
            // Instrumentation can restart the target IME process. Give the operator time to tap
            // the already-visible fixture editor and reopen it, but never inspect another app.
            val deadline = SystemClock.uptimeMillis() + 8_000L
            var imeRoot: AccessibilityNodeInfo? = null
            while (true) {
                assumeTrue("fixture lost focus", fixtureIsFocused())
                imeRoot = automation.windows.asSequence()
                    .filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                    .mapNotNull { it.root }
                    .firstOrNull { it.packageName?.toString() == targetPackage }
                if (imeRoot != null || SystemClock.uptimeMillis() >= deadline) break
                SystemClock.sleep(100L)
            }
            assertNotNull("target IME window unavailable", imeRoot)
            fun checkKey(id: String, required: Boolean) {
                assumeTrue("fixture lost focus", fixtureIsFocused())
                val nodes = imeRoot!!.findAccessibilityNodeInfosByViewId("$targetPackage:id/$id")
                if (!required && nodes.isEmpty()) return
                assertTrue("required key missing: $id", nodes.isNotEmpty())
                assertTrue("key is not actionable: $id", nodes.any { it.isClickable &&
                    it.actionList.any { action -> action.id == AccessibilityNodeInfo.ACTION_CLICK } })
                assertTrue("key has no accessible label: $id", nodes.any { !it.contentDescription.isNullOrBlank() || !it.text.isNullOrBlank() })
                assumeTrue("fixture lost focus", fixtureIsFocused())
            }
            checkKey("button_backspace", true)
            checkKey("button_return", true)
            checkKey("button_lang", args.getString("ime_expect_language_key") == "1")
        } finally {
            info.flags = previousFlags
            automation.serviceInfo = info
        }
    }
}
