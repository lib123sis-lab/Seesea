// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.media.MediaPlayer
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Optional fixed nine-second AVC test pattern in the test app cache. */
class VideoLoopInstrumentedTest {
    @Test fun importClipAndAdjustBothHandles() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val file = File(runner.targetContext.cacheDir, "seesea-loop-fixture.mp4")
        assumeTrue(file.isFile && android.os.Build.VERSION.SDK_INT >= 28)
        val activity = runner.startActivitySync(Intent(runner.targetContext,
            org.fcitx.fcitx5.android.ui.main.settings.theme.CustomThemeActivity::class.java)
            .putExtra("m56_debug_source", android.net.Uri.fromFile(file).toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun find(view: android.view.View): com.google.android.material.slider.RangeSlider? {
            if (view is com.google.android.material.slider.RangeSlider && view.isShown) return view
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount)
                find(view.getChildAt(i))?.let { return it }
            return null
        }
        try {
            var found = false
            val deadline = android.os.SystemClock.elapsedRealtime() + 12000
            while (!found && android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(150)
                runner.runOnMainSync {
                    val slider = find(activity.window.decorView) ?: return@runOnMainSync
                    if (slider.width == 0) return@runOnMainSync
                    assertEquals(0f, slider.values.first(), 0f)
                    assertEquals(9000f, slider.values.last(), 100f)
                    fun drag(from: Float, to: Float) {
                        val now = android.os.SystemClock.uptimeMillis()
                        for (j in 0..6) {
                            val x = slider.trackSidePadding + slider.trackWidth * (from + (to - from) * j / 6f)
                            val event = android.view.MotionEvent.obtain(now, now + 16L * j,
                                when (j) { 0 -> 0; 6 -> 1; else -> 2 }, x, slider.height / 2f, 0)
                            slider.dispatchTouchEvent(event)
                            event.recycle()
                        }
                    }
                    drag(0f, .25f)
                    drag(1f, .75f)
                    assertEquals(2250f, slider.values.first(), 100f)
                    assertEquals(6750f, slider.values.last(), 100f)
                    val reset = activity.window.decorView.findViewById<android.view.View>(android.R.id.content)
                    val actions = arrayListOf<android.view.View>()
                    reset.findViewsWithText(actions, activity.getString(org.fcitx.fcitx5.android.R.string.theme_video_full),
                        android.view.View.FIND_VIEWS_WITH_TEXT)
                    assertTrue(actions.first { it.isShown }.performClick())
                    assertEquals(0f, slider.values.first(), 0f)
                    assertEquals(9000f, slider.values.last(), 100f)
                    found = true
                }
            }
            assertTrue("video controls missing", found)
        } finally { runner.runOnMainSync { activity.finish() } }
    }

    @Test fun completeClipAndSegmentBothWrapAndStopWhenHidden() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val file = File(runner.targetContext.cacheDir, "seesea-loop-fixture.mp4")
        assumeTrue(file.isFile && android.os.Build.VERSION.SDK_INT >= 28)
        val activity = runner.startActivitySync(Intent(runner.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            lateinit var host: KeyboardBackdropView
            runner.runOnMainSync {
                host = KeyboardBackdropView(activity, preview = true)
                activity.setContentView(host)
            }
            val source = Theme.Custom.CustomBackground("", file.path, cropRect = null,
                videoLoop = true, videoDurationMs = 9000)
            fun player(): MediaPlayer? {
                val surface = host.getChildAt(1)
                return surface.javaClass.getDeclaredField("player").apply { isAccessible = true }
                    .get(surface) as? MediaPlayer
            }
            for (clip in listOf(source, source.copy(videoStartMs = 2000, videoEndMs = 3500))) {
                runner.runOnMainSync { host.imageDrawable = VideoPoster(ColorDrawable(), clip, KeycapStyle()) }
                var previous = -1
                var wrapped = false
                val deadline = android.os.SystemClock.elapsedRealtime() + 16000
                while (!wrapped && android.os.SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(100)
                    runner.runOnMainSync {
                        val mp = player() ?: return@runOnMainSync
                        if (!mp.isPlaying) return@runOnMainSync
                        val pos = mp.currentPosition
                        if (clip.videoEndMs != 0L) assertTrue("outside segment: $pos", pos in 1800..3800)
                        wrapped = previous > (if (clip.videoEndMs == 0L) 8000 else 3000) && pos < previous - 500
                        previous = pos
                    }
                }
                assertTrue("No wrap, last position $previous", wrapped)
            }
            runner.runOnMainSync {
                host.sessionActive = false
                assertNull(player())
            }
        } finally { runner.runOnMainSync { activity.finish() } }
    }
}
