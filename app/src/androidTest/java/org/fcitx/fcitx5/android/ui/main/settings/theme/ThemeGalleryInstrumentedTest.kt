/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.data.theme.FloatingContrast
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.design.IcePalette
import org.junit.Assert.*
import org.junit.Test
import org.fcitx.fcitx5.android.data.theme.AppearanceFonts
import org.fcitx.fcitx5.android.data.theme.CelestialBackdrop
import org.fcitx.fcitx5.android.data.theme.SceneryPhoto
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import java.io.File

class ThemeGalleryInstrumentedTest {
    @Test fun customPhotoAndBuiltInHaveIdenticalSliderRangesAndLabels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = androidx.appcompat.view.ContextThemeWrapper(
                instrumentation.targetContext, org.fcitx.fcitx5.android.R.style.Theme_FcitxSettingsTheme
            )
            fun sliders(theme: Theme): List<Triple<String, Float, Float>> {
                val panel = android.widget.LinearLayout(context)
                var draft = KeycapStyle()
                ThemeAdjustmentControls.bind(panel, theme, android.graphics.Color.BLACK, android.graphics.Color.GRAY,
                    android.graphics.Color.BLUE, mutableListOf(), { draft }, { draft = it }) {}
                return (0 until panel.childCount).mapNotNull { index ->
                    val slider = panel.getChildAt(index) as? com.google.android.material.slider.Slider
                        ?: return@mapNotNull null
                    Triple(slider.contentDescription.toString(), slider.valueFrom, slider.valueTo)
                }
            }
            val builtIn = sliders(ThemeManager.SceneryThemes.first())
            val personal = ThemePreset.TransparentDark.deriveCustomBackground("test", "unused", "unused")
            assertTrue(builtIn.isNotEmpty())
            assertEquals(builtIn, sliders(personal))
        }
    }

    @Test fun photoChoiceAndWaterOnlyApplyToTheCorrectPresets() {
        val scenes = ThemeManager.SceneryThemes + ThemeManager.LandmarkThemes
        assertTrue(scenes.all { SceneryPhoto.supported(it) })
        assertTrue(ThemeManager.UniverseThemes.none { SceneryPhoto.supported(it) })
        val water = setOf("Hutiaoxia", "Sanxia", "Qiantang", "Seine", "Thames")
        assertEquals(if (android.os.Build.VERSION.SDK_INT >= 28) water + setOf("Putuo", "Guilin", "Erhai") else water,
            scenes.map { it.name }.filter { SceneryPhoto.hasWater(it) }.toSet())
        assertFalse(KeycapStyle().sceneryPhoto)
        assertFalse(KeycapStyle().waterMotion)
    }

    @Test fun spaceCoversDecodeAndRemainDistinct() {
        val sky = ThemeManager.UniverseThemes
        assertEquals(listOf("Earth", "Moon", "Sun", "Mercury", "Venus", "Mars",
            "Jupiter", "Saturn", "Uranus", "Neptune", "Pluto", "Halley"), ThemeManager.SolarThemes.map { it.name })
        assertEquals(12, ThemeManager.ZodiacThemes.size)
        assertEquals(ThemeManager.SolarThemes + ThemeManager.ZodiacThemes, sky)
        assertEquals(GallerySection.Places.ordinal + 1, GallerySection.Universe.ordinal)
        val groups = listOf(ThemeManager.SceneryThemes, ThemeManager.LandmarkThemes, sky)
        assertEquals(listOf(12, 12, 24), groups.map { it.size })
        assertEquals(48, groups.flatten().map { it.name }.distinct().size)
        assertEquals(24, sky.map { it.backgroundAsset }.distinct().size)
        assertEquals(9, ThemeManager.GradientThemes.count { it.isDark })
        assertEquals(9, ThemeManager.GradientThemes.count { !it.isDark })
        groups.flatten().forEach {
            val bitmap = requireNotNull(org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop.bitmap(requireNotNull(it.backgroundAsset)))
            assertTrue(bitmap.width >= 300 && bitmap.height >= 300)
            val tile = requireNotNull(org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop.thumbnail(
                requireNotNull(it.backgroundAsset))) as android.graphics.drawable.BitmapDrawable
            assertTrue(maxOf(tile.bitmap.width, tile.bitmap.height) in 1..768)
            assertTrue(tile.bitmap.allocationByteCount <= bitmap.allocationByteCount)
            val sample = org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop.previewBitmap(
                requireNotNull(it.backgroundAsset))
            assertSame(tile.bitmap, sample)
        }
    }

    @Test fun galleryAndAnimationRecognizeRecoloredPlanetsOnly() {
        val style = KeycapStyle(celestialMotion = true)
        for (planet in ThemeManager.UniverseThemes) {
            val copy = planet.copy(isDark = !planet.isDark)
            assertTrue(CelestialBackdrop.isUniverse(copy))
            assertTrue(CelestialBackdrop.enabled(copy, style, true))
            assertFalse(CelestialBackdrop.enabled(copy, style, false))
            assertFalse(CelestialBackdrop.isUniverse(planet.deriveCustomNoBackground(planet.name)))
        }
    }

    @Test fun floatingCandidateLabelsTextCommentsAndArrowsRemainReadable() {
        for (theme in ThemeManager.BuiltinThemes) {
            val surface = androidx.core.graphics.ColorUtils.setAlphaComponent(theme.backgroundColor, 255)
            for (preferred in listOf(theme.candidateLabelColor, theme.candidateTextColor,
                theme.candidateCommentColor, theme.keyTextColor, surface, android.graphics.Color.TRANSPARENT)) {
                val ink = FloatingContrast.readableOn(theme, preferred)
                assertTrue(theme.name, androidx.core.graphics.ColorUtils.calculateContrast(ink, surface) >= 4.5)
            }
        }
    }

    @Test fun applyButtonAndSelectionMarkRemainReadable() {
        for (theme in ThemeManager.BuiltinThemes) {
            val background = androidx.core.graphics.ColorUtils.setAlphaComponent(theme.accentKeyBackgroundColor, 255)
            for (foreground in listOf(android.graphics.Color.BLACK, android.graphics.Color.WHITE, background)) {
                val color = ThemeContrast.readableOn(background, foreground)
                assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(color, background) >= 4.5)
            }
        }
    }

    @Test fun onlyOptedInUniverseDecksAnimate() {
        val enabled = KeycapStyle(celestialMotion = true)
        for (theme in ThemeManager.UniverseThemes + ThemeManager.SceneryThemes + ThemeManager.LandmarkThemes) {
            assertFalse(CelestialBackdrop.enabled(theme, KeycapStyle(), true))
            assertFalse(CelestialBackdrop.enabled(theme, enabled, false))
            assertEquals(theme in ThemeManager.UniverseThemes,
                CelestialBackdrop.enabled(theme, enabled, true))
        }
    }

    @Test fun fullToneRangePreservesOpacityAndContrast() {
        for (level in -100..100) {
            val style = org.fcitx.fcitx5.android.data.theme.KeycapStyle(tone = level)
            for ((base, ink) in listOf(0x88ffffff.toInt() to android.graphics.Color.BLACK,
                0xff702914.toInt() to android.graphics.Color.WHITE)) {
                val color = style.keyColor(base, ink)
                assertEquals(android.graphics.Color.alpha(base), android.graphics.Color.alpha(color))
                if (level == -100 && ink == android.graphics.Color.BLACK) {
                    val dim = style.keyColor(0x88c9b2a2.toInt(), 0xff291d14.toInt())
                    assertEquals(android.graphics.Color.WHITE, style.readableInk(0xff291d14.toInt(), dim, 0xffad633a.toInt()))
                }
                assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(ink,
                    androidx.core.graphics.ColorUtils.setAlphaComponent(color, 255)) >= 4.5)
            }
        }
    }

    @Test fun importedFontsCoexistWithLegacyAndRejectCorruptFiles() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(app.cacheDir, "library-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        val ctx = object : android.content.ContextWrapper(app) {
            override fun getFilesDir() = dir
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(dir.name, mode)
        }
        try {
            val old = File(dir, "appearance-font")
            app.assets.open("fonts/LXGWWenKai-Regular.ttf").use { input ->
                old.outputStream().use { input.copyTo(it) }
            }
            assertEquals(old.name, AppearanceFonts.selected(ctx))
            val (entry, _) = AppearanceFonts.importFont(ctx, android.net.Uri.fromFile(old))
            assertEquals(2, AppearanceFonts.entries(ctx).size)
            AppearanceFonts.importFont(ctx, android.net.Uri.fromFile(old))
            assertEquals(2, AppearanceFonts.entries(ctx).size)
            val invalid = File(dir, "invalid.ttf").apply { writeText("fake font") }
            assertTrue(runCatching { AppearanceFonts.importFont(ctx, android.net.Uri.fromFile(invalid)) }.isFailure)
            assertFalse(AppearanceFonts.remove(ctx, entry.id))
            assertEquals(old.name, AppearanceFonts.entries(ctx).single().id)
        } finally {
            app.deleteSharedPreferences(dir.name)
            dir.deleteRecursively()
        }
    }

    @Test fun everyShippedThemeIncludingDynamicColorsResolvesBySavedName() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val themes = ThemeManager.getAllThemes().filterNot { it is Theme.Custom }
            assertEquals(2, themes.filterIsInstance<Theme.Monet>().size)
            assertEquals(setOf("南看海·浅色", "南看海·深色"), themes.filter { ThemeManager.isCharacter(it) }.map { it.name }.toSet())
            for (old in listOf("刘看山", "武斗酷猫")) for (mode in listOf("浅色", "深色")) {
                assertEquals("南看海·$mode", ThemeManager.resolveTheme("$old·$mode")?.name)
            }
            assertEquals(themes.size, themes.distinctBy { it.name }.size)
            for (theme in themes) assertEquals(theme.name, theme, ThemeManager.resolveTheme(theme.name))
        }
    }

    @Test fun keyboardColorsFollowRuntimeVariantWithoutOverridingCustomOrCharacter() {
        val theme = Theme.Runtime(ThemePreset.PixelLight)
        assertEquals(IcePalette.light, IcePalette.forKeyboard(theme))
        theme.update(ThemePreset.PixelDark)
        assertEquals(IcePalette.dark, IcePalette.forKeyboard(theme))
        theme.update(ThemePreset.PixelLight.deriveCustomNoBackground("PixelLight"))
        assertNull(IcePalette.forKeyboard(theme))
        theme.update(org.fcitx.fcitx5.android.data.theme.PenguinTheme.Dark)
        assertNull(IcePalette.forKeyboard(theme))
    }
}
