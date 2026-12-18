package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import org.junit.Assert.*
import org.junit.Test

class WaterCurrentInstrumentedTest {
    @Test fun scenesStopOnSessionEndAndResumeOnlyOnVisibleHosts() {
        val runner = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val activity = runner.startActivitySync(android.content.Intent(runner.targetContext,
            org.fcitx.fcitx5.android.ui.main.MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            runner.waitForIdleSync()
            runner.runOnMainSync {
                val parent = android.widget.FrameLayout(activity)
                val host = KeyboardBackdropView(activity)
                parent.addView(host)
                activity.setContentView(parent)
                val river = SceneryPhoto(ColorDrawable(), "Putuo", "theme/scenery/anqing.webp", KeycapStyle(), true)
                host.sessionActive = true
                host.imageDrawable = river
                assertTrue(river.isVisible)
                host.sessionActive = false
                assertFalse(river.isVisible)
                parent.visibility = android.view.View.GONE
                host.sessionActive = true
                assertFalse(river.isVisible)
                parent.visibility = android.view.View.VISIBLE
                assertTrue(river.isVisible)
                val planet = CelestialBackdrop(ColorDrawable(), "Moon", "theme/scenery/moon.jpg")
                host.imageDrawable = planet
                assertFalse(river.isVisible)
                assertTrue(planet.isVisible)
                parent.removeView(host)
                assertFalse(planet.isVisible)
                parent.addView(host)
                assertTrue(planet.isVisible)
                host.sessionActive = false
                assertFalse(planet.isVisible)
            }
        } finally { runner.runOnMainSync { activity.finish() } }
    }

    @Test fun liveCapturesDecodeAsAnimation() {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 28)
        val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.assets
        for (id in listOf("anqing", "guilin", "erhai")) {
            val source = android.graphics.ImageDecoder.createSource(assets, "theme/scenery/$id-motion.webp")
            val clip = android.graphics.ImageDecoder.decodeDrawable(source)
            assertTrue(id, clip is android.graphics.drawable.AnimatedImageDrawable)
            assertEquals(768, clip.intrinsicWidth)
        }
    }

    @Test fun foregroundAnchorsDoNotCoverOpenWater() {
        fun check(scene: String, height: Int, fixed: List<Pair<Int, Int>>, water: List<Pair<Int, Int>>) {
            val bitmap = Bitmap.createBitmap(768, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            val result = Bitmap.createBitmap(768, height, Bitmap.Config.ARGB_8888)
            RiverForeground(scene, bitmap).draw(Canvas(result))
            for ((x, y) in fixed) assertEquals("$scene anchor $x,$y", -1, result.getPixel(x, y))
            for ((x, y) in water) assertEquals("$scene water $x,$y", 0, result.getPixel(x, y))
            bitmap.recycle()
            result.recycle()
        }
        check("Guilin", 612, listOf(541 to 428, 537 to 490, 174 to 473, 507 to 558),
            listOf(362 to 521, 550 to 559, 736 to 601))
        check("Erhai", 432, listOf(501 to 390, 80 to 416), listOf(561 to 360))
        check("Putuo", 576, listOf(181 to 371, 667 to 368), listOf(397 to 380, 128 to 491))
    }

    @Test fun currentChangesWaterPixelsAndKeepsSkyStill() {
        for (name in listOf("Sanxia", "Hutiaoxia", "Qiantang", "Seine", "Thames")) {
            val theme = ThemeManager.SceneryThemes.first { it.name == name } as Theme.Builtin
            val src = requireNotNull(ThemeSceneryBackdrop.bitmap(requireNotNull(theme.backgroundAsset)))
            val water = SceneryPhoto(ColorDrawable(), name, requireNotNull(theme.backgroundAsset), KeycapStyle(), true)
            fun frame(time: Double): IntArray {
                val bmp = Bitmap.createBitmap(480, 240, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                canvas.scale(480f / (if (name == "Qiantang") 960 else 1440), 240f / (if (name == "Qiantang") 749 else 720))
                water.drawCurrent(canvas, src, time)
                val pixels = IntArray(480 * 240)
                bmp.getPixels(pixels, 0, 480, 0, 0, 480, 240)
                bmp.recycle()
                return pixels
            }
            val a = frame(0.0)
            val b = frame(.45)
            assertArrayEquals("same tick: $name", b, frame(.45))
            assertArrayEquals("rewind: $name", a, frame(0.0))
            val period = when (name) { "Qiantang" -> 1.8; "Hutiaoxia" -> 1.35; "Seine", "Thames" -> 2.1; else -> 3.6 }
            val before = frame(period - .001)
            val after = frame(period + .001)
            fun change(x: IntArray, y: IntArray) = x.indices.sumOf {
                kotlin.math.abs((x[it] and 255) - (y[it] and 255)).toLong()
            }
            assertTrue("wrap discontinuity: $name", change(before, after) < change(a, b))
            // Fixed landmarks inside the vertical band of water, in 1440 x 720 coordinates.
            val landmarks = when (name) {
                "Sanxia" -> listOf(576 to 621, 474 to 459, 630 to 495, 171 to 663)
                "Hutiaoxia" -> listOf(1050 to 621, 1092 to 648)
                "Thames" -> listOf(570 to 579, 1074 to 570)
                "Seine" -> listOf(231 to 633, 318 to 663, 651 to 714)
                else -> emptyList()
            }
            for ((x, y) in landmarks) {
                assertEquals("$name: masked landmark $x,$y", 0, b[y / 3 * 480 + x / 3])
            }
            if (name == "Seine" || name == "Thames") {
                // A global crossfade between just two parcels caused visible sharp/soft pulses.
                val contrast = (0..12).map { tick ->
                    val pixels = frame(tick * period / 12)
                    var energy = 0.0
                    for (y in 202..235) for (x in 145..470) {
                        val i = y * 480 + x
                        val delta = (pixels[i] and 255) - (pixels[i-1] and 255)
                        energy += delta * delta
                    }
                    kotlin.math.sqrt(energy)
                }
                val ratio = contrast.min() / contrast.max()
                assertTrue("$name ripple contrast $ratio", ratio > .83)
            }
            val mid = frame(period / 2 - .001)
            val next = frame(period / 2 + .001)
            assertTrue("half wrap: $name", change(mid, next) < change(a, b))
            if (name == "Hutiaoxia") assertEquals(0, b[70 * 480 + 250])
            assertTrue(name, (0 until 480 * 45).all { a[it] == 0 && b[it] == 0 })
            val changed = a.indices.count { a[it] != b[it] }
            // Only the distant sliver of river moves in the new gorge photograph.
            if (name == "Hutiaoxia") assertTrue("$name: $changed", changed in 20..900)
            else assertTrue("$name: $changed", changed > 500)
        }
    }

    /** Optional contact sheet source for inspecting actual renderer output without device wallpaper. */
    @Test fun exportCurrentWhenRequested() {
        val registry = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue(registry.getString("waterPreview") == "1")
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val output = java.io.File(context.cacheDir, "water-preview")
        output.mkdirs()
        for (name in listOf("Sanxia", "Hutiaoxia", "Qiantang", "Seine", "Thames")) {
            val theme = ThemeManager.SceneryThemes.first { it.name == name } as Theme.Builtin
            val asset = requireNotNull(theme.backgroundAsset)
            val src = requireNotNull(ThemeSceneryBackdrop.bitmap(asset))
            val water = SceneryPhoto(ColorDrawable(), name, asset, KeycapStyle(), true)
            val frame = Bitmap.createBitmap(960, 480, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frame)
            val width = if (name == "Qiantang") 960 else 1440
            val height = if (name == "Qiantang") 749 else 720
            canvas.scale(960f / width, 960f / width)
            canvas.translate(0f, (width * .5f - height) * .5f)
            val bounds = android.graphics.Rect(0, 0, width, height)
            val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            repeat(144) { index ->
                canvas.drawBitmap(src, null, bounds, paint)
                water.drawCurrent(canvas, src, index / 24.0)
                java.io.File(output, "$name-$index.jpg").outputStream().buffered().use {
                    check(frame.compress(Bitmap.CompressFormat.JPEG, 96, it))
                }
            }
            frame.recycle()
        }
    }
}
