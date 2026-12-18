/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.bar

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.ClipData
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Injects a synthetic history event into the active keyboard only. No clipboard or DB writes. */
class ClipboardSuggestionImeFixtureTest {
    @Test
    fun explicitFillAndOrdinaryPasteReachTheNoLearningEditor() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("clipboard_ime_fixture") == "1" && Build.VERSION.SDK_INT >= 24)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue("clipboard suggestions are disabled", AppPrefs.getInstance().clipboard.clipboardSuggestion.getValue())
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val info = automation.serviceInfo
        val flags = info.flags
        val target = instrumentation.targetContext
        val label = target.getString(R.string.i18n_m2_bar_fill_code_desc)
        info.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = info
        try {
            val editor = awaitNode {
                fixtureRoot(automation)?.let { root -> find(root) { it.isEditable && it.isFocused && !it.isPassword } }
                    ?.takeIf { node -> node.text?.toString() == "No learning" ||
                        (Build.VERSION.SDK_INT >= 26 && node.hintText?.toString() == "No learning" && node.text.isNullOrEmpty()) }
            }
            assertNotNull("Open the empty No learning field in the synthetic fixture", editor)
            val keyboard = awaitNode { keyboardRoot(automation, target.packageName) }
            assertNotNull("Target keyboard is unavailable", keyboard)
            assertNotNull("Synthetic fixture lost focus", fixtureRoot(automation))

            instrumentation.runOnMainSync {
                publishToKeyboard(ClipboardEntry(text = "验证码：012345"))
            }
            val fill = awaitNode {
                if (fixtureRoot(automation) == null) return@awaitNode null
                keyboardRoot(automation, target.packageName)?.let { root ->
                    find(root) { it.isClickable && it.contentDescription?.toString() == label }
                }
            }
            assertNotNull("Synthetic clipboard suggestion did not expose its fill action", fill)
            assertNotNull("Synthetic fixture lost focus", fixtureRoot(automation))
            assertTrue(fill!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val result = awaitNode {
                fixtureRoot(automation)?.let { root -> find(root) { it.isEditable && it.isFocused } }
                    ?.takeIf { it.text?.toString() == "012345" }
            }
            assertEquals("012345", result?.text?.toString())

            val ordinaryText = "abc123"
            assertNotNull("Synthetic fixture lost focus", fixtureRoot(automation))
            instrumentation.runOnMainSync {
                val richClip = ClipData.newHtmlText("synthetic", ordinaryText, "<b>abc</b>123")
                publishToKeyboard(requireNotNull(ClipboardEntry.fromClipData(richClip)))
            }
            val paste = awaitNode {
                if (fixtureRoot(automation) == null) return@awaitNode null
                keyboardRoot(automation, target.packageName)?.let { root ->
                    find(root) { node -> node.contentDescription?.toString() == ordinaryText }
                        ?.let(::clickableAncestor)
                }
            }
            assertNotNull("Synthetic clipboard suggestion did not expose a normal paste action", paste)
            assertNotNull("Synthetic fixture lost focus", fixtureRoot(automation))
            assertTrue(paste!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val afterPaste = awaitNode {
                fixtureRoot(automation)?.let { root -> find(root) { it.isEditable && it.isFocused } }
                    ?.takeIf { it.text?.toString() == "012345abc123" }
            }
            assertEquals("012345abc123", afterPaste?.text?.toString())
        } finally {
            info.flags = flags
            automation.serviceInfo = info
        }
    }

    private fun publishToKeyboard(entry: ClipboardEntry) {
        val listenersField = ClipboardManager::class.java.getDeclaredField("onUpdateListeners")
        listenersField.isAccessible = true
        val listeners = listenersField.get(ClipboardManager) as Set<*>
        val keyboardListeners = synchronized(listeners) {
            listeners.filterIsInstance<ClipboardManager.OnClipboardUpdateListener>()
                .filter { it.javaClass.name.contains(".input.bar.KawaiiBarComponent") }
        }
        assertEquals("Only the editor's candidate bar should receive this fixture event", 1, keyboardListeners.size)
        keyboardListeners.single().onUpdate(entry)
    }

    private fun fixtureRoot(automation: UiAutomation): AccessibilityNodeInfo? =
        automation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            ?.root?.takeIf { it.packageName?.toString() == "org.fcitx.v058fixture" }

    private fun keyboardRoot(automation: UiAutomation, packageName: String): AccessibilityNodeInfo? =
        automation.windows.asSequence().filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == packageName }

    private fun awaitNode(query: () -> AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val deadline = SystemClock.uptimeMillis() + 8_000
        do {
            query()?.let { return it }
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        return null
    }

    private fun find(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { find(it, predicate) }?.let { return it }
        }
        return null
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
}
