// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.dict.PersonalDictionaryRepository
import org.fcitx.fcitx5.android.data.dict.SharedPreferencesUserDictStorage
import org.fcitx.fcitx5.android.data.dict.UserDictStore
import org.fcitx.fcitx5.android.data.dict.UserDictEntry
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.ui.main.settings.PersonalDictionaryFragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class PersonalDictionaryMulticodeUiTest {
    @get:Rule val activityRule = object : ActivityTestRule<MainActivity>(MainActivity::class.java) {
        override fun getActivityIntent() = android.content.Intent(android.content.Intent.ACTION_RUN)
    }

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val app get() = instrumentation.targetContext
    private fun resource(id: Int) = app.resources.getResourceName(id)

    @Test
    fun pageAddsEditsAndDeletesOnlyTheChosenPronunciation() {
        val fixtureName = "e6-dictionary-ui-${UUID.randomUUID()}"
        val store = UserDictStore(SharedPreferencesUserDictStorage(app, fixtureName))
        val ranker = UserCandidateRanker(object : UserCandidateRanker.Storage {
            private var payload: String? = null
            override fun read() = payload
            override fun write(content: String) { payload = content }
        })
        val repository = PersonalDictionaryRepository(store, ranker)
        repository.add("行家", "hangjia", 15, translation = "expert", position = 2).getOrThrow()
        repository.importEntries(listOf(UserDictEntry("词库测试", "cikuceshi")), "fixture.tsv")
        assertEquals("fixture.tsv", repository.importBatches().single().name)
        assertEquals(1, repository.importBatches().single().count)
        val page = PersonalDictionaryFragment(repository)
        val previousFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
        var container: FrameLayout? = null
        val activity = activityRule.activity
        try {
            instrumentation.runOnMainSync {
                val overlay = FrameLayout(activity).apply { id = View.generateViewId() }
                container = overlay
                activity.addContentView(overlay, ViewGroup.LayoutParams(-1, -1))
                activity.supportFragmentManager.beginTransaction().add(overlay.id, page).commitNow()
            }
            awaitRow("hangjia")
            assertTrue(rows().none { it.text.toString().contains("cikuceshi") })
            // The activity may use a different locale from targetContext. Resolve the
            // button inside this library's row; never click a neighbouring word's delete.
            val library = waitFor("fixture.tsv library row") {
                automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(resource(R.id.personal_dict_word))
                    ?.firstOrNull { it.isVisibleToUser && it.text?.toString() == "fixture.tsv" }
            }
            val remove = buttonInRow(library, R.id.personal_dict_delete)
            assertTrue(remove.isEnabled && remove.isClickable && remove.isVisibleToUser)
            assertTrue(!remove.contentDescription.isNullOrBlank())
            click(remove)
            assertTrue(awaitNode("android:id/message").text.toString().contains("fixture.tsv"))
            click(awaitNode("android:id/button1"))
            waitFor("library removed") { rows().singleOrNull()?.takeIf { repository.importBatches().isEmpty() } }
            assertNull(store.find("词库测试", "cikuceshi"))
            awaitRow("hangjia")
            click(awaitNode(resource(R.id.personal_dict_add)))
            setText(awaitNode(resource(R.id.personal_dict_dialog_word_input)), "行家")
            setText(awaitNode(resource(R.id.personal_dict_dialog_code_input)), "XINGJIA")
            setText(awaitNode(resource(R.id.personal_dict_dialog_position_input)), "60")
            click(awaitNode("android:id/button1"))
            awaitRow("xingjia")
            awaitRow("hangjia")
            assertEquals(60, store.find("行家", "xingjia")?.position)

            click(buttonOf("hangjia", R.id.personal_dict_edit))
            val position = awaitNode(resource(R.id.personal_dict_dialog_position_input))
            assertEquals("2", position.text?.toString())
            setText(position, "83")
            click(awaitNode("android:id/button1"))
            waitFor("new position shown on hangjia") {
                rows().firstOrNull { it.text?.toString()?.let { text -> text.endsWith(" · hangjia") && "83" in text } == true }
            }
            assertEquals(60, store.find("行家", "xingjia")?.position)

            click(buttonOf("xingjia", R.id.personal_dict_delete))
            val message = awaitNode("android:id/message")
            assertTrue(message.text.toString().contains("xingjia"))
            click(awaitNode("android:id/button1"))
            waitFor("only hangjia remains visible") {
                rows().singleOrNull()?.takeIf { it.text?.toString()?.endsWith(" · hangjia") == true }
            }
            val reloaded = UserDictStore(SharedPreferencesUserDictStorage(app, fixtureName))
            assertNull(reloaded.find("行家", "xingjia"))
            assertEquals("expert", reloaded.find("行家", "hangjia")?.translation)
            assertEquals(83, reloaded.find("行家", "hangjia")?.position)
            assertEquals(15, reloaded.find("行家", "hangjia")?.weight)
            assertEquals(listOf("hangjia" to 1.5), ranker.entries().map { it.code to it.count })
        } finally {
            instrumentation.runOnMainSync {
                if (page.isAdded) activity.supportFragmentManager.beginTransaction().remove(page).commitNow()
                container?.let { (it.parent as? ViewGroup)?.removeView(it) }
            }
            automation.serviceInfo = automation.serviceInfo.apply { flags = previousFlags }
            if (Build.VERSION.SDK_INT >= 24) app.deleteSharedPreferences(fixtureName)
        }
    }

    private fun rows(): List<AccessibilityNodeInfo> =
        automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(resource(R.id.personal_dict_meta)).orEmpty()

    private fun awaitRow(code: String): AccessibilityNodeInfo = waitFor("visible row for $code") {
        rows().firstOrNull { it.text?.toString()?.endsWith(" · $code") == true }
    }

    private fun buttonOf(code: String, id: Int): AccessibilityNodeInfo =
        buttonInRow(awaitRow(code), id)

    private fun buttonInRow(row: AccessibilityNodeInfo, id: Int): AccessibilityNodeInfo {
        var ancestor = row.parent
        while (ancestor != null && ancestor.viewIdResourceName != resource(R.id.personal_dict_list)) {
            val buttons = ancestor.findAccessibilityNodeInfosByViewId(resource(id))
            if (buttons.isNotEmpty()) return buttons.single()
            ancestor = ancestor.parent
        }
        error("No button $id in row ${row.text}")
    }

    private fun awaitNode(id: String): AccessibilityNodeInfo = waitFor("visible $id") {
        automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull { it.isVisibleToUser }
    }

    private fun click(node: AccessibilityNodeInfo) {
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun setText(node: AccessibilityNodeInfo, text: String) {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
    }

    private fun <T> waitFor(label: String, evaluate: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + 8_000
        do {
            evaluate()?.let { return it }
            SystemClock.sleep(80)
        } while (SystemClock.uptimeMillis() < deadline)
        error("Timed out waiting for $label")
    }
}
