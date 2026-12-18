// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.common.CandidateClipboard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class ClipboardGuardSystemTest {
    @Test fun systemClipboardPreservesEnabledAndDisabledSensitivity() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Clipboard writes are global. Run only on a disposable, isolated test device.
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedClipboardFixture") == "true")
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        val target = instrumentation.targetContext
        val clipboard = target.getSystemService(ClipboardManager::class.java)
        val id = UUID.randomUUID().toString()
        val label = "synthetic-clipboard-$id"
        val candidateEnabled = "synthetic-candidate-enabled-$id"
        val candidateDisabled = "synthetic-candidate-disabled-$id"
        val prefsName = "clipboard-guard-test-$id"
        val testContext = instrumentation.context
        val isolated = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                testContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        }
        val intent = Intent(target, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        var original: ClipData? = null
        var wroteClipboard = false
        try {
            val deadline = SystemClock.uptimeMillis() + 5_000
            var focused = false
            while (!focused && SystemClock.uptimeMillis() < deadline) {
                instrumentation.runOnMainSync { focused = activity.hasWindowFocus() }
                if (!focused) SystemClock.sleep(40)
            }
            assumeTrue("Clipboard reader must be foreground", focused)
            instrumentation.runOnMainSync { original = clipboard.primaryClip }
            val before = original
            // Restoring URI grants or intents from another app is not reliable.
            assumeTrue(before == null || (0 until before.itemCount).all { index ->
                val item = before.getItemAt(index)
                item.uri == null && item.intent == null && item.text != null
            })
            ClipboardGuard.setSensitiveMarking(isolated, true)
            instrumentation.runOnMainSync {
                wroteClipboard = true
                ClipboardGuard.setPrimaryClip(isolated, ClipData.newPlainText(label, "synthetic-enabled-$id"))
                val enabled = requireNotNull(clipboard.primaryClip)
                assertTrue(enabled.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
                assertTrue(requireNotNull(ClipboardEntry.fromClipData(enabled)).sensitive)
                CandidateClipboard.copy(isolated, candidateEnabled)
                val candidate = requireNotNull(clipboard.primaryClip)
                assertTrue(candidate.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
                assertTrue(candidate.getItemAt(0).text.toString() == candidateEnabled)
            }
            ClipboardGuard.setSensitiveMarking(isolated, false)
            instrumentation.runOnMainSync {
                ClipboardGuard.setPrimaryClip(isolated, ClipData.newPlainText(label, "synthetic-disabled-$id"))
                val disabled = requireNotNull(clipboard.primaryClip)
                assertFalse(disabled.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
                assertFalse(requireNotNull(ClipboardEntry.fromClipData(disabled)).sensitive)
                CandidateClipboard.copy(isolated, candidateDisabled)
                val candidate = requireNotNull(clipboard.primaryClip)
                assertFalse(candidate.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
                assertTrue(candidate.getItemAt(0).text.toString() == candidateDisabled)
            }
        } finally {
            instrumentation.runOnMainSync {
                // Do not overwrite a newer clipboard entry from another process.
                val current = clipboard.primaryClip
                val isOwnTestClip = current?.description?.label?.toString() == label ||
                    (current?.description?.label?.toString() == "candidate" && current.itemCount > 0 &&
                        current.getItemAt(0).text?.toString() in setOf(candidateEnabled, candidateDisabled))
                if (wroteClipboard && isOwnTestClip) {
                    if (original == null) clipboard.clearPrimaryClip()
                    else clipboard.setPrimaryClip(requireNotNull(original))
                }
                activity.finish()
            }
            testContext.deleteSharedPreferences(prefsName)
        }
    }
}
