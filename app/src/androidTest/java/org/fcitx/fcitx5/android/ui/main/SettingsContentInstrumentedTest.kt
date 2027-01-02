// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.descendants
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.input.keycustom.KeyCatalog
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeySlot
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.fcitx.fcitx5.android.data.theme.ContrastCheck
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyEditSession
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyEditorPage
import org.fcitx.fcitx5.android.ui.main.settings.theme.FontLibraryFragment
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SettingsContentInstrumentedTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app = runner.targetContext

    private fun themed(mode: Int, scale: Float = 1f): ContextThemeWrapper {
        val config = Configuration(app.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            fontScale = scale
        }
        return ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_FcitxSettingsTheme)
    }

    @Test fun translationHintIsReadableOnBothSurfaces() = runner.runOnMainSync {
        for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val ctx = themed(mode)
            val editor = LayoutInflater.from(ctx).inflate(R.layout.hy_direction, null)
                .findViewById<EditText>(R.id.hy_inline_input)
            assertEquals(ctx.getString(R.string.hy_write), editor.hint.toString())
            assertEquals(ctx.getColor(R.color.settings_secondary), editor.currentHintTextColor)
            for (surface in listOf(R.color.settings_header, R.color.settings_background)) {
                assertTrue(ContrastCheck.isReadable(editor.currentHintTextColor, ctx.getColor(surface)))
            }
        }
    }

    @Test fun keyControlsStayAlignedWithOrWithoutAStoredAction() = runner.runOnMainSync {
        for ((width, scale) in listOf(360 to 1f, 700 to 1.3f, 920 to 1f)) {
            val ctx = themed(Configuration.UI_MODE_NIGHT_NO, scale)
            val scope = MainScope()
            val page = KeyEditorPage(ctx, KeyEditSession(), scope)
            try {
                page.refresh()
                val root = page.root
                fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec(page.ui.dp(dp), View.MeasureSpec.EXACTLY)
                val bound = KeySlot(KeyRef("pinyin_26", "a"), KeyGesture.TAP)
                page.session.refresh(mapOf(bound to KeyBinding.Text("多行文字\nsecond line")))
                fun controls(slot: KeySlot): List<Rect> {
                    page.choose(slot)
                    root.measure(exact(width), exact(760))
                    root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                    val rects = listOf(R.string.key_ext_handle_enabled, R.string.key_ext_handle_hidden,
                        R.string.key_ext_handle_off, R.string.delete, R.string.keymap_group_tools,
                        R.string.keymap_group_keyboard, R.string.key_ext_phrase).map { name ->
                        val cell = root.descendants.filterIsInstance<TextView>().single {
                            it.text.toString() == ctx.getString(name) && it.isClickable
                        }
                        assertTrue(cell.width > 0 && cell.height >= page.ui.dp(48))
                        Rect(0, 0, cell.width, cell.height).apply { root.offsetDescendantRectToMyCoords(cell, this) }
                    }
                    // The preview can have a different number of rows on another layout.
                    val top = rects.first().top
                    rects.forEach { it.offset(0, -top) }
                    return rects
                }
                val expected = controls(KeySlot(KeyRef("pinyin_26", "b"), KeyGesture.TAP))
                assertEquals(expected, controls(KeySlot(KeyRef("pinyin_26", "b"), KeyGesture.taps(5))))
                assertEquals(expected, controls(bound))
                if (width == 360 && InstrumentationRegistry.getArguments().getString("isolatedSettingsFixture") == "true") {
                    for (layout in KeyCatalog.layouts(ctx).keys) {
                        for (key in KeyCatalog.rows(ctx, layout).flatten().distinct()) {
                            if (HandleMode.isHandle(key)) continue // Drag handles only have the visibility selector.
                            assertEquals(key.toString(), expected, controls(KeySlot(key, KeyGesture.TAP)))
                        }
                    }
                }
            } finally {
                page.dispose()
                scope.cancel()
            }
        }
    }

    @Test fun fontPageHasContentBeforeTheImportScanCanResume() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedSettingsFixture") == "true")
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.PRODUCT.contains("sdk_gphone"))
        val activity = runner.startActivitySync(Intent(app, MainActivity::class.java)
            .setAction(Intent.ACTION_RUN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        runner.runOnMainSync {
            try {
                val page = FontLibraryFragment()
                activity.supportFragmentManager.beginTransaction().add(android.R.id.content, page).commitNow()
                val list = page.requireView() as RecyclerView
                // Preview, built-ins, import, size and color are present in the same main-thread turn.
                val fixed = KeyboardFontFamily.entries.count { it != KeyboardFontFamily.Imported } + 4
                assertTrue(requireNotNull(list.adapter).itemCount >= fixed)
            } finally {
                activity.finish()
            }
        }
    }
}
