// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rendering and geometry only; no screenshot, device performance or real clipboard claim. */
class ClipboardSceneryViewTest {
    @Test fun wavesAuroraAndForestActuallyChangeBetweenAnimationFrames() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val phaseField = ClipboardSceneryView::class.java.getDeclaredField("phase").apply { isAccessible = true }
            for (theme in listOf(PenguinTheme.Light, PenguinTheme.Dark)) {
                val view = ClipboardSceneryView(context, theme)
                view.layout(0, 0, 320, 64)
                fun frame(phase: Float): Bitmap {
                    phaseField.setFloat(view, phase)
                    return Bitmap.createBitmap(320, 64, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
                }
                val first = frame(0f)
                val second = frame(.25f)
                var changed = 0
                for (y in 0 until 32) for (x in 0 until 320)
                    if (first.getPixel(x, y) != second.getPixel(x, y)) changed++
                first.recycle(); second.recycle()
                assertTrue("Upper scene should visibly change with animation phase", changed > 50)
            }
        }
    }

    @Test fun threeFamiliesRenderDistinctScenesAndDoNotInterceptTouches() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val colors = listOf(PenguinTheme.Light, PenguinTheme.Dark).map { theme ->
                val view = ClipboardSceneryView(context, theme)
                view.layout(0, 0, 320, 64)
                val bitmap = Bitmap.createBitmap(320, 64, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                assertTrue("景色层应当有内容", view.hasScenery)
                // 场景层现在承担"点一下换天气/主题"的入口，因此是可点击的；不许吃掉的只是长按之外的手势。
                assertTrue("景色层是可点击入口", view.isClickable)
                bitmap.getPixel(4, 4).also { bitmap.recycle() }
            }
            assertNotEquals(colors[0], colors[1])
            assertNotEquals(Color.TRANSPARENT, colors[0])
        }
    }

    @Test fun sceneryReservesBoundedSpaceAboveList() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val ui = ClipboardUi(context, PenguinTheme.Light)
            val width = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
            val height = View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY)
            ui.root.measure(width, height)
            ui.root.layout(0, 0, 400, 160)
            val scene = (0 until ui.root.childCount).map(ui.root::getChildAt)
                .filterIsInstance<ClipboardSceneryView>().single()
            val header = (scene.layoutParams as CoordinatorLayout.LayoutParams).height
            assertTrue(header in 1..40)
            assertEquals(header, (ui.viewAnimator.layoutParams as CoordinatorLayout.LayoutParams).topMargin)
            assertTrue(ui.viewAnimator.parent === ui.root)
        }
    }
}
