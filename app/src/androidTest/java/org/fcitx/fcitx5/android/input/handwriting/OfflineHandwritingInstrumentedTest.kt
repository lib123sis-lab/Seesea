// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin

import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingFusion
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel
import org.junit.Assert.*
import org.junit.Test

/** Exercises real MotionEvent capture, Android Canvas and bundled ORT. */
class OfflineHandwritingInstrumentedTest {
    @Test fun candidatesUseSharedFontAndSpSizeOnAndroid() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val keyboard = org.fcitx.fcitx5.android.input.candidates.CandidateItemUi(context,
                org.fcitx.fcitx5.android.data.theme.Theme.Runtime(org.fcitx.fcitx5.android.data.theme.PenguinTheme.Light)).text
            val handwriting = android.widget.Button(context).apply {
                org.fcitx.fcitx5.android.input.candidates.CandidateTypography.apply(this)
            }
            assertEquals(20f * context.resources.displayMetrics.scaledDensity, handwriting.textSize, .01f)
            assertEquals(keyboard.textSize, handwriting.textSize, .01f)
            assertEquals(keyboard.typeface, handwriting.typeface)
        }
    }
    @Test fun touchCaptureRespectsCanvasCoordinatesAndResizing() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val pad = InkPad(instrumentation.targetContext) {}
            android.widget.FrameLayout(instrumentation.targetContext).addView(pad)
            pad.layout(0, 0, 400, 800)
            val now = SystemClock.uptimeMillis()
            for ((action, x, y) in listOf(Triple(MotionEvent.ACTION_DOWN, 20f, 40f),
                Triple(MotionEvent.ACTION_MOVE, 200f, 300f), Triple(MotionEvent.ACTION_UP, 380f, 760f))) {
                MotionEvent.obtain(now, now + action, action, x, y, 0).also { pad.dispatchTouchEvent(it); it.recycle() }
            }
            val density = pad.resources.displayMetrics.density
            assertTrue(pad.hasInk())
            assertEquals(20f / density, pad.snapshot()[0][0][0], .001f)
            assertEquals(760f / density, pad.snapshot()[0].last()[1], .001f)
            pad.layout(0, 0, 800, 400)
            assertTrue(pad.hasInk())
            val resized = pad.snapshot().single()
            assertEquals(40f / density, resized.first()[0], .001f)
            assertEquals(20f / density, resized.first()[1], .001f)
            assertEquals(760f / density, resized.last()[0], .001f)
            assertEquals(380f / density, resized.last()[1], .001f)
        }
    }
    @Test fun bundledModelUsesSingleGlyphDecoderWithActualAndroidRasterizer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Independent synthetic trace of 可. It is not this user's handwriting sample.
        val strokes = listOf(
            arrayOf(floatArrayOf(20f, 20f), floatArrayOf(180f, 20f)),
            arrayOf(floatArrayOf(50f, 65f), floatArrayOf(50f, 135f), floatArrayOf(115f, 135f)),
            arrayOf(floatArrayOf(50f, 65f), floatArrayOf(115f, 65f), floatArrayOf(115f, 135f)),
            arrayOf(floatArrayOf(150f, 20f), floatArrayOf(150f, 180f), floatArrayOf(120f, 170f))
        )
        NeuralModel(context).use { model ->
            val result = model.recognize(strokes, true)
            assertTrue("Synthetic 可 must be available in supported candidates", result.candidates.any { it.text == "可" })
            assertTrue(result.candidates.size <= 12)
            for (candidate in result.candidates) {
                assertEquals(1, candidate.text.codePointCount(0, candidate.text.length))
                assertTrue(candidate.score.isFinite() && candidate.score >= 0)
                candidate.ctcProbability?.let { assertTrue(it in 0.0..1.0) }
            }
            assertTrue(result.inferenceMillis >= 0)
        }
    }

    @Test fun stationaryDotDistinguishesYuFromWang() {
        val yu = listOf(
            listOf(floatArrayOf(30f, 25f), floatArrayOf(166f, 22f)),
            listOf(floatArrayOf(40f, 95f), floatArrayOf(154f, 92f)),
            listOf(floatArrayOf(99f, 26f), floatArrayOf(98f, 173f)),
            listOf(floatArrayOf(12f, 178f), floatArrayOf(187f, 174f)),
            listOf(floatArrayOf(147f, 134f), floatArrayOf(147f, 134f)),
        )
        NeuralModel(InstrumentationRegistry.getInstrumentation().targetContext).use { model ->
            val earlyDot = yu.take(3) + listOf(yu[4], yu[3])
            for ((expected, ink) in listOf("玉" to yu, "王" to yu.dropLast(1), "玉" to earlyDot)) {
                val cleaned = HandwritingPreprocess.preprocess(ink).map { it.toTypedArray() }
                val words = HandwritingFusion.keyboardWords(model.recognizeFused(cleaned, true, null))
                // Out-of-order strokes must still offer the glyph for a manual tap.
                if (ink === earlyDot) assertTrue("Early dot: $words", expected in words)
                else assertEquals("Synthetic $expected: $words", expected, words.firstOrNull())
            }
        }
    }

    @Test fun rasterOnlyNameGlyphsInKeyboardResults() {
        // Synthetic stroke order, in dp. No handwriting captured from the device.
        fun stroke(vararg points: Int) = Array(points.size / 2) { n ->
            floatArrayOf(points[2 * n].toFloat(), points[2 * n + 1].toFloat())
        }
        fun ji(x: Int) = listOf(
            stroke(x, 46, x + 84, 42), stroke(x + 42, 15, x + 42, 87),
            stroke(x + 9, 89, x + 75, 85), stroke(x + 12, 114, x + 17, 181),
            stroke(x + 12, 116, x + 74, 111, x + 69, 178), stroke(x + 17, 176, x + 69, 173),
        )
        val yue = listOf(
            stroke(14, 34, 84, 31), stroke(51, 33, 50, 144), stroke(20, 91, 77, 87),
            stroke(11, 158, 87, 131), stroke(108, 22, 106, 106, 100, 151, 80, 186),
            stroke(108, 22, 181, 19, 180, 183, 154, 172),
            stroke(109, 75, 174, 71), stroke(108, 124, 175, 121),
        )
        NeuralModel(InstrumentationRegistry.getInstrumentation().targetContext).use { model ->
            for ((expected, ink) in listOf("喆" to ji(10) + ji(107), "玥" to yue)) {
                val cleaned = HandwritingPreprocess.preprocess(ink.map { it.toList() }).map { it.toTypedArray() }
                for ((mode, sample) in listOf("raw" to ink, "cleaned" to cleaned)) {
                    val result = model.recognizeFused(sample, true, null)
                    val words = HandwritingFusion.keyboardWords(result)
                    assertEquals("Synthetic $mode $expected: $words", expected, words.firstOrNull())
                    assertNotNull(HandwritingPinyin.annotate(expected))
                    assertTrue(words.size <= HandwritingFusion.SCROLLABLE_LIMIT)
                }
            }
        }
    }
}
