// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keyboard

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.IsolatedCandidateTestContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeyModeCommandsTest {
    @Test fun removedKeyboardStaysRestorableButIsNoLongerOffered() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        IsolatedCandidateTestContext(target).use { isolated ->
            // KeyboardModeStore.of opens preferences through applicationContext.
            val context = object : ContextWrapper(isolated) {
                override fun getApplicationContext(): Context = this
            }
            val store = KeyboardModeStore.of(context)
            val all = KeyboardMode.compatible.map { it.id }
            store.setEnabled(all)
            val labels = KeyModeCommands.enabled(context)
            assertEquals(all, labels.keys.toList())
            assertTrue(labels.values.all { it.isNotBlank() })
            assertTrue(all.all(KeyModeCommands::valid))

            val subset = listOf("fr", "pinyin_9", "handwriting", "sp_xiaohe", "english")
            store.setEnabled(subset)
            assertEquals(subset, KeyModeCommands.enabled(context).keys.toList())
            assertEquals(labels.getValue("pinyin_26"), KeyModeCommands.label(context, "pinyin_26"))
            assertTrue(KeyModeCommands.valid("pinyin_26"))
            assertFalse(KeyModeCommands.valid("numbers"))
            assertNull(KeyModeCommands.label(context, "numbers"))
        }
    }
}
