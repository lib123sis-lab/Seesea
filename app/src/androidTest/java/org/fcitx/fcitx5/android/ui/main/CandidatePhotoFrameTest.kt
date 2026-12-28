// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.graphics.Bitmap
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import androidx.core.view.children
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.candidates.CandidateLabel
import org.fcitx.fcitx5.android.ui.main.settings.theme.candidatePreviewRow
import org.junit.Assert.*
import org.junit.Test
import splitties.dimensions.dp

class CandidatePhotoFrameTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()

    private fun CandidatePhotoFrame.send(action: Int, span: Float, count: Int, elapsed: Long, offset: Float = 0f) {
        val pointers = Array(count) { MotionEvent.PointerProperties().apply {
            id = it
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }
        val points = Array(count) { MotionEvent.PointerCoords().apply {
            x = 540f + offset + (if (it == 0) -span else span)
            y = 760f
            pressure = 1f
            size = 1f
        } }
        val event = MotionEvent.obtain(100L, 100L + elapsed, action, count, pointers, points,
            0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        dispatchTouchEvent(event)
        event.recycle()
    }

    @Test fun parallelPanFromRestDoesNotNeedAnotherPinch() = runner.runOnMainSync {
        val frame = CandidatePhotoFrame(runner.targetContext)
        frame.layout(0, 0, 1080, 1520)
        val source = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        frame.bind(source, floatArrayOf(.5f, .5f, 2f, 0f))
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        frame.send(MotionEvent.ACTION_DOWN, 180f, 1, 0)
        frame.send(MotionEvent.ACTION_POINTER_DOWN or second, 180f, 2, 10)
        frame.send(MotionEvent.ACTION_MOVE, 180f, 2, 50, 125f)
        val moved = frame.position()
        assertTrue(moved[0] < .46f)
        assertEquals(2f, moved[2], .001f)
        frame.send(MotionEvent.ACTION_POINTER_UP or second, 180f, 2, 60, 125f)
        frame.send(MotionEvent.ACTION_UP, 180f, 1, 80, 125f)
        assertArrayEquals(moved, frame.position(), .001f)
        source.recycle()
    }

    @Test fun pinchAndRestorePreserveTheSelectedRegion() = runner.runOnMainSync {
        val frame = CandidatePhotoFrame(runner.targetContext)
        frame.layout(0, 0, 1080, 1520)
        val source = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.BLUE)
        for (x in 300..500) for (y in 250..350) source.setPixel(x, y, Color.RED)
        frame.bind(source)
        frame.send(MotionEvent.ACTION_DOWN, 80f, 1, 0)
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        frame.send(MotionEvent.ACTION_POINTER_DOWN or second, 80f, 2, 10)
        for (i in 1..8) frame.send(MotionEvent.ACTION_MOVE, 80f + i * 50f, 2, 10L + i * 30L)
        val centered = frame.position()
        frame.send(MotionEvent.ACTION_MOVE, 480f, 2, 260, 50f)
        val moved = frame.position()
        assertTrue("pan follows both fingers", moved[0] < centered[0] - .005f)
        assertEquals(centered[2], moved[2], .001f)
        frame.send(MotionEvent.ACTION_POINTER_UP or second, 480f, 2, 270, 50f)
        frame.send(MotionEvent.ACTION_UP, 480f, 1, 280, 50f)
        val saved = frame.position()
        assertTrue("pinch must zoom", saved[2] > 1.5f)
        val before = requireNotNull(frame.snapshot())
        val restored = CandidatePhotoFrame(runner.targetContext)
        restored.layout(0, 0, 1080, 1520)
        restored.bind(source, saved)
        val after = requireNotNull(restored.snapshot())
        assertTrue(before.sameAs(after))
        before.recycle()
        after.recycle()
        source.recycle()
    }

    @Test fun themePreviewUsesCompactCandidatesAndReflowsWhenResized() = runner.runOnMainSync {
        val ctx = runner.targetContext
        val words = listOf("一", "二", "三", "四", "五", "六", "七", "八")
        val row = candidatePreviewRow(ctx, ThemeManager.activeTheme, words)
        fun labels(width: Int): List<String> {
            row.measure(View.MeasureSpec.makeMeasureSpec(ctx.dp(width), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(ctx.dp(48), View.MeasureSpec.EXACTLY))
            return row.children.filterIsInstance<CandidateLabel>().map { it.text.toString() }.toList()
        }
        assertEquals(words.take(6), labels(320))
        assertEquals(words, labels(700))
        assertEquals(words.take(6), labels(320))
    }

    @Test fun secondRotationDuringDecodePreservesFraming() = runner.runOnMainSync {
        val pending = CandidatePhotoFrame(runner.targetContext)
        val position = floatArrayOf(.35f, .61f, 4f, 1f)
        pending.restorePosition(position)
        assertArrayEquals(position, pending.position(), .0001f)
        val frame = CandidatePhotoFrame(runner.targetContext)
        frame.restorePosition(pending.position())
        frame.layout(0, 0, 1080, 1520)
        val source = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        frame.bind(source)
        assertArrayEquals(position, frame.position(), .0001f)
        source.recycle()
    }

    @Test fun draggedEdgesRotationAndZoomStayFilled() = runner.runOnMainSync {
        val frame = CandidatePhotoFrame(runner.targetContext)
        frame.layout(0, 0, 1080, 1520)
        val source = Bitmap.createBitmap(240, 1200, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.BLUE)
        for (y in 0..149) for (x in 0 until source.width) source.setPixel(x, y, Color.RED)
        frame.bind(source)
        fun drag(y: Float) {
            for ((i, a) in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP).withIndex()) {
                val e = MotionEvent.obtain(100L, 100L + 50L * i, a, 500f, if (i == 0) 700f else y, 0)
                frame.dispatchTouchEvent(e)
                e.recycle()
            }
        }
        drag(20000f)
        val top = requireNotNull(frame.snapshot())
        assertEquals(Color.RED, top.getPixel(top.width / 2, top.height / 2))
        top.recycle()
        for (turn in 0..3) for (zoom in listOf(1f, 12f)) for (end in listOf(0f, 1f)) {
            frame.bind(source, floatArrayOf(end, end, zoom, turn.toFloat()))
            val bitmap = requireNotNull(frame.snapshot())
            for (x in listOf(0, bitmap.width / 2, bitmap.width - 1))
                for (y in listOf(0, bitmap.height / 2, bitmap.height - 1))
                    assertEquals("turn=$turn zoom=$zoom end=$end ($x,$y)", 255, Color.alpha(bitmap.getPixel(x, y)))
            bitmap.recycle()
        }
        source.recycle()
    }
}
