// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipActionPolicy.ClipAction
import org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardSelectionTest {
    @Test fun selectedOutlineChangesWithThemeAndClearsWithoutTintingCardContent() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val context = runner.targetContext
            val theme = Theme.Runtime(ThemePreset.MaterialLight)
            val text = ClipboardEntryUi(context, theme, 8f).root
            val adapter = ClipboardAdapter(theme, 8f, { -1 }, {}, {})
            val list = ClipboardListAdapter(context, theme, adapter, 8f, {}, { _, _ -> }, { _, _ -> })
            val cached = SyncImages.Cached(context.cacheDir.resolve("test.png"), Uri.EMPTY, "image/png")
            list.submitImages(listOf(ClipboardListAdapter.ImageRow(cached, false, null, 0L)))
            val image = list.createViewHolder(FrameLayout(context), list.getItemViewType(0)).itemView
            val bitmap = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            fun checkOutline(expected: Int) {
                for (card in listOf(text, image)) {
                    bitmap.eraseColor(Color.TRANSPARENT)
                    requireNotNull(card.foreground).apply {
                        setBounds(0, 0, bitmap.width, bitmap.height)
                        draw(canvas)
                    }
                    assertEquals(expected, bitmap.getPixel(80, 0))
                    assertEquals(Color.TRANSPARENT, bitmap.getPixel(80, 40))
                }
            }
            theme.update(ThemePreset.MaterialLight, Color.BLUE)
            checkOutline(Color.TRANSPARENT)
            text.isSelected = true
            image.isSelected = true
            checkOutline(Color.BLUE)
            theme.update(ThemePreset.MaterialDark, Color.RED)
            checkOutline(Color.RED)
            text.isSelected = false
            image.isSelected = false
            checkOutline(Color.TRANSPARENT)
        }
    }

    @Test fun imageAndTextReuseTheSheetWithoutLeakingActions() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val ctx = runner.targetContext
            val sheet = ClipboardActionSheet(ctx, Theme.Runtime(ThemePreset.MaterialLight))
            val anchor = View(ctx)
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val thumbnail = sheet.root.descendants.filterIsInstance<ImageView>().single()
            val calls = mutableListOf<String>()
            fun buttons() = sheet.root.descendants.filterIsInstance<TextView>()
                .filter { it.visibility == View.VISIBLE && it.isClickable }.toList()
            fun click(label: Int) {
                assertTrue(buttons().single { it.text.toString() == ctx.getString(label) }.performClick())
                assertFalse(sheet.isVisible)
                assertFalse(anchor.isSelected)
                assertNull(thumbnail.drawable)
            }
            fun text() = sheet.show(
                ClipboardActionSheet.Preview.Text("sample", listOf(ClipAction.OPEN),
                    { calls.add("select") }, { calls.add("translate") }, { calls.add(it.name) }),
                false, { calls.add("text-pin") }, { calls.add("text-send") }, { calls.add("text-delete") }
            )
            fun image(available: Boolean = true) = sheet.show(
                ClipboardActionSheet.Preview.Image(anchor, if (available) bitmap else null) { calls.add("copy") },
                true, { calls.add("pin=$it") }, { calls.add("send") }, { calls.add("delete") }
            )

            text()
            sheet.hideImage()
            assertTrue(sheet.isVisible)
            val oldOpen = buttons().single { it.text.toString() == ctx.getString(R.string.i18n_input_clip_action_open) }
            image()
            assertFalse(oldOpen.performClick())
            assertTrue(sheet.isVisible)
            assertTrue(anchor.isSelected)
            assertEquals(listOf(R.string.unpin, R.string.i18n_input_clip_copy, R.string.clipboard_sync_share_send,
                R.string.delete).map { ctx.getString(it) }, buttons().map { it.text.toString() })
            click(R.string.i18n_input_clip_copy)
            image()
            click(R.string.clipboard_sync_share_send)
            image()
            text()
            assertFalse(anchor.isSelected)
            assertNull(thumbnail.drawable)
            click(R.string.hy_translate)
            text()
            click(R.string.clip_batch)
            text()
            click(R.string.i18n_input_clip_action_open)
            image(false)
            assertEquals(2, buttons().size)
            click(R.string.unpin)
            image(false)
            click(R.string.delete)
            image()
            sheet.hideImage()
            assertFalse(sheet.isVisible)
            assertNull(thumbnail.drawable)
            assertFalse(anchor.isSelected)
            assertFalse(bitmap.isRecycled)
            bitmap.recycle()
            assertEquals(listOf("copy", "send", "translate", "select", "OPEN", "pin=false", "delete"), calls)
        }
    }
}
