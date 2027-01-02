// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.data.picker.PickerData
import android.view.View
import android.content.Context
import android.widget.FrameLayout
import androidx.core.view.allViews
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.TextKeyView
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.fcitx.fcitx5.android.input.popup.EmojiModifier
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class PickerSearchPopupInstrumentedTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Test fun symbolPagesIgnoreOldHidesAndNeverConsumeLongPressForWordActions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val activity = activityRule.activity
            val storeKey = "g30_test_${UUID.randomUUID()}"
            val parent = FrameLayout(activity)
            activity.addContentView(parent, FrameLayout.LayoutParams(900, 600))
            val hidden = org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
            val added = listOf("?", ":", ";", "_", "^", "→").filter { hidden.hide(it) }
            try {
                val actions = mutableListOf<PopupAction>()
                val popup = PopupActionListener { actions.add(it) }
                val adapter = PickerPagesAdapter(
                    ThemeManager.activeTheme, KeyActionListener { _, _ -> }, popup,
                    PickerData.Symbol,
                    PickerPageUi.Density.High, storeKey, picker = PickerWindow.Key.Symbol
                )
                val recycler = RecyclerView(activity).apply {
                    layoutManager = LinearLayoutManager(activity)
                    this.adapter = adapter
                }
                parent.addView(recycler, FrameLayout.LayoutParams(900, 600))
                recycler.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
                recycler.layout(0, 0, 900, 600)
                val holder = recycler.findViewHolderForAdapterPosition(0) as PickerPagesAdapter.ViewHolder
                fun checkPage(index: Int, expected: List<String>) {
                    adapter.onBindViewHolder(holder, index)
                    val keys = holder.ui.root.allViews.filterIsInstance<TextKeyView>()
                        .filter { it.isEnabled }.toList()
                    assertEquals(expected, keys.map { it.mainText.text.toString() })
                    for (key in keys) assertFalse(key.mainText.text.toString(), key.performLongClick())
                }
                adapter.insertRecent("?")
                checkPage(0, listOf("?"))
                var index = 1
                for ((_, symbols) in PickerData.Symbol) {
                    for (page in symbols.toList().chunked(PickerPageUi.Density.High.pageSize)) {
                        checkPage(index++, page)
                    }
                }
                assertEquals(adapter.itemCount, index)
                checkPage(0, listOf("?"))
                assertTrue(hidden.all().containsAll(added))
            } finally {
                added.forEach { hidden.restore(it) }
                (parent.parent as? android.view.ViewGroup)?.removeView(parent)
                FcitxApplication.getInstance().directBootAwareContext
                    .getSharedPreferences("picker_recently_used", Context.MODE_PRIVATE).edit()
                    .remove(storeKey).remove("$storeKey.seeded").remove("$storeKey.pinned").commit()
            }
        }
    }

    @Test fun sameHolderSwitchesBetweenRecentAndCategoryWithoutLosingPopup() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val activity = activityRule.activity
            val storeKey = "g30_test_${UUID.randomUUID()}"
            val parent = FrameLayout(activity)
            activity.addContentView(parent, FrameLayout.LayoutParams(900, 600))
            try {
                val actions = mutableListOf<PopupAction>()
                val popup = PopupActionListener { actions.add(it) }
                val adapter = PickerPagesAdapter(
                    ThemeManager.activeTheme, KeyActionListener { _, _ -> }, popup,
                    listOf(PickerData.Category("synthetic") to arrayOf("👍")),
                    PickerPageUi.Density.Medium, storeKey, picker = PickerWindow.Key.Emoji
                )
                val recycler = RecyclerView(activity).apply {
                    layoutManager = LinearLayoutManager(activity)
                    this.adapter = adapter
                }
                parent.addView(recycler, FrameLayout.LayoutParams(900, 600))
                recycler.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
                recycler.layout(0, 0, 900, 600)
                val holder = recycler.findViewHolderForAdapterPosition(0) as PickerPagesAdapter.ViewHolder
                assertNull(holder.ui.popupActionListener)
                // Exercise a rebind of the same still-attached holder, not just a fresh attachment.
                adapter.onBindViewHolder(holder, 1)
                assertSame(popup, holder.ui.popupActionListener)
                val key = holder.ui.root.allViews.filterIsInstance<TextKeyView>()
                    .first { it.mainText.text.toString() == EmojiModifier.getPreferredTone("👍") }
                key.performLongClick()
                assertTrue(actions.any { it is PopupAction.ShowKeyboardAction && it.keyboard.label == "👍" })
                if (EmojiModifier.isSupported()) {
                    val variants = EmojiModifier.produceSkinTones("👍")
                    assertNotNull("device font must support at least one thumb skin tone", variants)
                    assertTrue(variants!!.any { it.startsWith("👍") && it != "👍" })
                }
                adapter.onBindViewHolder(holder, 0)
                assertNull(holder.ui.popupActionListener)
            } finally {
                (parent.parent as? android.view.ViewGroup)?.removeView(parent)
                FcitxApplication.getInstance().directBootAwareContext
                    .getSharedPreferences("picker_recently_used", Context.MODE_PRIVATE).edit()
                    .remove(storeKey).remove("$storeKey.seeded").remove("$storeKey.pinned").commit()
            }
        }
    }
}
