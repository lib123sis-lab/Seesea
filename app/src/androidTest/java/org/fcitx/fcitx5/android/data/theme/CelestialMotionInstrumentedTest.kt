// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class CelestialMotionInstrumentedTest {
    @Test fun everyPackagedSceneMovesAndRestoresCanvas() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val contact = Bitmap.createBitmap(1080, 960, Bitmap.Config.ARGB_8888)
        val sheet = Canvas(contact)
        val themes = ThemeManager.UniverseThemes
        assertEquals(24, themes.size)
        val credits = runner.targetContext.assets.open("theme/credits.txt").bufferedReader().use { it.readText() }
        assertTrue(credits.contains("© 鲤白 · CC BY-SA 4.0"))
        val tile = Bitmap.createBitmap(270, 160, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        val before = IntArray(270 * 160)
        val after = IntArray(before.size)
        val scenes = mutableListOf<Pair<CelestialBackdrop, Bitmap>>()
        val portrait = Bitmap.createBitmap(160, 270, Bitmap.Config.ARGB_8888)
        val tall = Canvas(portrait)
        themes.forEachIndexed { index, theme ->
            val asset = requireNotNull(theme.backgroundAsset)
            val photo = requireNotNull(ThemeSceneryBackdrop.previewBitmap(asset)) { asset }
            val scene = CelestialBackdrop(ColorDrawable(), theme.name, asset)
            scene.setBounds(0, 0, tile.width, tile.height)
            fun sample(seconds: Double, pixels: IntArray) {
                tile.eraseColor(theme.backgroundColor)
                scene.render(c, photo, seconds)
                assertEquals(1, c.saveCount)
                tile.getPixels(pixels, 0, 270, 0, 0, 270, 160)
            }
            sample(0.0, before)
            sample(3.0, after)
            assertTrue(theme.name, before.indices.count { before[it] != after[it] } > 100)
            sheet.drawBitmap(tile, (index % 4) * 270f, (index / 4) * 160f, null)
            scene.setBounds(0, 0, 160, 270)
            portrait.eraseColor(0)
            scene.render(tall, photo, 110.0)
            assertEquals(1, tall.saveCount)
            portrait.getPixels(after, 0, 160, 0, 0, 160, 270)
            assertTrue(theme.name, after.all { it != 0 })
            scene.setBounds(0, 0, 270, 160)
            scenes.add(scene to photo)
        }
        if (InstrumentationRegistry.getArguments().getString("skyMovie") == "1") {
            runner.targetContext.cacheDir.resolve("sky-motion.mjpeg").outputStream().buffered().use { out ->
                repeat(192) { frame ->
                    scenes.forEachIndexed { i, (scene, photo) ->
                        tile.eraseColor(themes[i].backgroundColor)
                        scene.render(c, photo, frame / 24.0)
                        sheet.drawBitmap(tile, (i % 4) * 270f, (i / 4) * 160f, null)
                    }
                    check(contact.compress(Bitmap.CompressFormat.JPEG, 91, out))
                }
            }
        }
        if (InstrumentationRegistry.getArguments().getString("skySheet") == "1") {
            runner.targetContext.cacheDir.resolve("sky-check.png").outputStream().use {
                contact.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
