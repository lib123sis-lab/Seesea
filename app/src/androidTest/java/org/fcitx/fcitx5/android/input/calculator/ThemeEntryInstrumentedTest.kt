// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.calculator

import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.recyclerview.widget.RecyclerView
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ui.TitleUi
import org.fcitx.fcitx5.android.input.toolbar.ToolbarManagerRow
import org.fcitx.fcitx5.android.input.toolbar.ToolbarOrderAdapter
import org.fcitx.fcitx5.android.ui.common.materialThemedContext
import org.fcitx.fcitx5.android.ui.main.settings.theme.CharacterThemeCard
import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.junit.Assert.*
import org.junit.Test

/** Real Android construction tests. Must be executed on a device, not merely compiled. */
class ThemeEntryInstrumentedTest {
    @Test fun characterEntryHasAnUntintedPortraitAndRecycledRowsClearIt() {
        val i = InstrumentationRegistry.getInstrumentation()
        i.runOnMainSync {
            val context = materialThemedContext(ContextThemeWrapper(i.targetContext, R.style.Theme_InputViewTheme), PenguinTheme.Light)
            val entry = ToolbarManagerRow.Entry("penguin", "Theme", "order", "hidden", false)
            val adapter = ToolbarOrderAdapter(context, listOf(entry, entry.copy(id = "voice", name = "Voice")),
                excluded = { emptySet() }, toggle = { _, _ -> }, reorder = { _, _ -> }, moveTool = { _, _, _ -> })
            val holder = adapter.onCreateViewHolder(RecyclerView(context), adapter.getItemViewType(0))
            adapter.onBindViewHolder(holder, 0)
            val line = (holder.itemView as ViewGroup).getChildAt(0) as ViewGroup
            val title = line.getChildAt(0) as TextView
            assertFalse(title.isLongClickable)
            val icon = requireNotNull(title.compoundDrawablesRelative[0])
            val side = icon.intrinsicWidth
            val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            try {
                icon.draw(Canvas(bitmap))
                val pixels = IntArray(side * side)
                bitmap.getPixels(pixels, 0, side, 0, 0, side, side)
                assertTrue(pixels.toSet().size > 32)
            } finally {
                bitmap.recycle()
            }
            adapter.onBindViewHolder(holder, 1)
            assertNull(title.compoundDrawablesRelative[0])
        }
    }

    @Test fun characterCardFitsBothVariantsAndResizesInPlace() {
        val i = InstrumentationRegistry.getInstrumentation()
        i.runOnMainSync {
            val context = materialThemedContext(i.targetContext, PenguinTheme.Light)
            val card = CharacterThemeCard(context)
            for (theme in listOf(PenguinTheme.Light, PenguinTheme.Dark)) {
                card.bind(theme, selected = true)
                for (dp in listOf(296, 576, 1100, 296)) {
                    val width = (dp * context.resources.displayMetrics.density).toInt()
                    card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    card.layout(0, 0, width, card.measuredHeight)
                    val art = card.getChildAt(0)
                    val column = card.getChildAt(1) as ViewGroup
                    val title = column.getChildAt(0) as ViewGroup
                    val name = title.getChildAt(0) as TextView
                    val sky = Bitmap.createBitmap(96, 56, Bitmap.Config.ARGB_8888)
                    try {
                        val surface = card.background
                        val previous = surface.copyBounds()
                        surface.setBounds(0, 0, sky.width, sky.height)
                        surface.draw(Canvas(sky))
                        surface.bounds = previous
                        for (x in listOf(36, 54, 72)) {
                            val color = sky.getPixel(x, 18)
                            assertEquals(theme.isDark, ColorUtils.calculateLuminance(color) < .18)
                            assertTrue(ColorUtils.calculateContrast(name.currentTextColor, color) >= 4.5)
                        }
                    } finally {
                        sky.recycle()
                    }
                    val keyboard = column.getChildAt(1)
                    assertTrue(art.width > 0 && art.height > 0 && keyboard.width > 0 && keyboard.height > 0)
                    assertTrue(art.right <= column.left || column.right <= art.left)
                    assertTrue(title.bottom <= keyboard.top && keyboard.bottom <= column.height)
                    assertTrue(column.bottom <= card.height && art.bottom <= card.height)
                }
            }
            card.recycle()
        }
    }

    @Test fun handwritingToolbarCleanupRestoresWorkingReturnButton() {
        val i = InstrumentationRegistry.getInstrumentation()
        i.runOnMainSync {
            val ui = TitleUi(i.targetContext, ThemeManager.activeTheme)
            val back = ui.root.getChildAt(0)
            var returned = false
            ui.addExtension(View(i.targetContext), false)
            assertEquals(View.GONE, back.visibility)
            ui.removeExtension()
            ui.setTitle("计算器")
            ui.setReturnButtonOnClickListener { returned = true }
            assertEquals(View.VISIBLE, back.visibility)
            back.performClick()
            assertTrue(returned)
        }
    }
}
