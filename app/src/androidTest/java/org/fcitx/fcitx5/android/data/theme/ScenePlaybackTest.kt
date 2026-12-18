// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Test
import org.junit.Assert.*

class ScenePlaybackTest {
    @Test fun visibleScenesAdvance() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val activity = runner.startActivitySync(Intent(runner.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val failed = mutableListOf<String>()
        try {
            lateinit var host: KeyboardBackdropView
            runner.runOnMainSync {
                host = KeyboardBackdropView(activity, preview = true)
                val parent = FrameLayout(activity)
                parent.addView(host, FrameLayout.LayoutParams(-1, 750, android.view.Gravity.CENTER))
                activity.setContentView(parent)
            }
            val style = KeycapStyle(sceneryPhoto = true, waterMotion = true, celestialMotion = true)
            fun pixels(): IntArray {
                val screen = runner.uiAutomation.takeScreenshot()
                val data = IntArray(14400)
                for (n in data.indices) data[n] = screen.getPixel((n % 144) * screen.width / 144,
                    screen.height / 2 - 350 + n / 144 * 7)
                screen.recycle()
                return data
            }
            val themes: List<Theme.Builtin> = ThemeManager.SceneryThemes.filter { SceneryPhoto.hasWater(it.name) } +
                ThemeManager.UniverseThemes
            for (theme in themes) {
                runner.runOnMainSync {
                    val base = ColorDrawable(theme.keyboardColor)
                    val asset = requireNotNull(theme.backgroundAsset)
                    host.imageDrawable = if (CelestialBackdrop.enabled(theme, style, true))
                        CelestialBackdrop(base, theme.name, asset)
                    else SceneryPhoto(base, theme.name, asset, style, style.waterMotion)
                }
                Thread.sleep(800)
                val start = pixels()
                Thread.sleep(600)
                val end = pixels()
                val delta = start.indices.count {
                    kotlin.math.abs(android.graphics.Color.green(start[it]) - android.graphics.Color.green(end[it])) >= 3
                }
                android.util.Log.i("SceneCheck", theme.name + " pixels=" + delta)
                if (delta < 30) failed.add(theme.name)
            }
            assertTrue(failed.toString(), failed.isEmpty())
        } finally { runner.runOnMainSync { activity.finish() } }
    }
}
