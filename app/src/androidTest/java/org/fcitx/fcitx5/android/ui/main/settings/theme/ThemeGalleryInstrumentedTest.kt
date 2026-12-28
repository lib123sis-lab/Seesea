/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.fcitx.fcitx5.android.data.theme.FloatingContrast
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop
import org.fcitx.fcitx5.android.design.IcePalette
import org.junit.Assert.*
import org.junit.Test
import org.fcitx.fcitx5.android.data.theme.AppearanceFonts
import org.fcitx.fcitx5.android.data.theme.CelestialBackdrop
import org.fcitx.fcitx5.android.data.theme.SceneryPhoto
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import java.io.File
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.allViews
import org.fcitx.fcitx5.android.data.theme.KeyboardAppearance
import org.fcitx.fcitx5.android.data.theme.PenguinTheme

class ThemeGalleryInstrumentedTest {
    @Test fun tappingASwatchPreviewsImmediatelyAndKeepsLegacyStyleValues() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ctx = androidx.appcompat.view.ContextThemeWrapper(
                instrumentation.targetContext, org.fcitx.fcitx5.android.R.style.Theme_FcitxSettingsTheme
            )
            val panel = LinearLayout(ctx)
            val theme = ThemeManager.GradientThemes.first()
            // The old draft ends before any swatch or per-theme glass setting.
            val old = KeycapStyle.fromState(intArrayOf(0, 83, 37, 86, 0, -22))
            assertEquals(86, old.brightness)
            assertEquals(-22, old.tone)
            assertNull(old.primaryColor)
            var draft = old
            var preview: KeycapStyle? = null
            ThemeAdjustmentControls.bind(panel, theme, Color.BLACK, Color.GRAY, Color.BLUE,
                mutableListOf(), { draft }, { draft = it }) { preview = draft }
            val palette = ThemeSwatches.surfaces(theme)
            val board = panel.allViews.filterIsInstance<ThemeColorBoard>().single()
            val editor = board.parent as View
            assertEquals(View.GONE, editor.visibility)
            for (index in 0..1) {
                val label = ctx.getString(org.fcitx.fcitx5.android.R.string.theme_swatch_index, index + 1)
                val swatch = panel.allViews.single { it.contentDescription == label }
                assertTrue(swatch.performClick())
                assertEquals(View.VISIBLE, editor.visibility)
                assertEquals(old.copy(tints = palette, primaryColorIndex = index), preview)
                assertEquals(palette[index].color, requireNotNull(draft.primaryColor))
                assertEquals(draft, KeycapStyle.fromState(draft.toState()))
            }
            board.layout(0, 0, 800, 400)
            fun touch(action: Int, x: Float, y: Float) {
                val event = MotionEvent.obtain(0L, 0L, action, x, y, 0)
                try {
                    assertTrue(board.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
            touch(MotionEvent.ACTION_DOWN, 400f, 200f)
            touch(MotionEvent.ACTION_MOVE, 799f, 0f)
            assertEquals(palette[1].copy(shade = 100, rich = 100), draft.tints[1])
            assertEquals(draft, preview)
            touch(MotionEvent.ACTION_UP, 0f, 399f)
            assertEquals(palette[1].copy(shade = -100, rich = -100), draft.tints[1])
            assertEquals(palette[0], draft.tints[0])
            assertEquals(draft, preview)
            val reset = ctx.getString(org.fcitx.fcitx5.android.R.string.theme_reset_color)
            assertTrue(panel.allViews.filterIsInstance<android.widget.TextView>().single { it.text == reset }.performClick())
            assertEquals(View.GONE, editor.visibility)
            assertEquals(old, preview)
        }
    }

    @Test fun glassToggleChangesOnlyItsOwnFlag() {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ctx = androidx.appcompat.view.ContextThemeWrapper(
                instrumentation.targetContext, org.fcitx.fcitx5.android.R.style.Theme_FcitxSettingsTheme
            )
            val panel = LinearLayout(ctx)
            val theme = ThemeManager.SceneryThemes.first()
            val original = KeycapStyle.read(ctx, theme.name)
            var draft = original.copy(glass = false)
            ThemeAdjustmentControls.bind(panel, theme, Color.BLACK, Color.GRAY, Color.BLUE,
                mutableListOf(), { draft }, { draft = it }) {}
            val toggle = panel.findViewById<androidx.appcompat.widget.SwitchCompat>(
                org.fcitx.fcitx5.android.R.id.keyboard_glass_switch)
            toggle.isChecked = true
            assertEquals(original.copy(glass = true), draft)
            toggle.isChecked = false
            assertEquals(original.copy(glass = false), draft)
            assertEquals(original, KeycapStyle.read(ctx, theme.name))
        }
    }

    @Test fun onlyCustomCaptionsRenameAndRecyclingClearsTheirGestures() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ctx = androidx.appcompat.view.ContextThemeWrapper(
                instrumentation.targetContext, org.fcitx.fcitx5.android.R.style.Theme_FcitxSettingsTheme
            )
            val builtin = ThemePreset.TransparentDark
            val custom = builtin.deriveCustomNoBackground("sample-id").copy(displayName = "Ocean")
            val actions = mutableListOf<String>()
            val adapter = object : ThemeListAdapter() {
                override fun onAddNewTheme() = Unit
                override fun onSelectTheme(theme: Theme) { actions.add("preview:" + theme.name) }
                override fun onRenameTheme(theme: Theme.Custom) { actions.add("name:" + theme.name) }
                override fun onLongPressTheme(theme: Theme) { actions.add("menu:" + theme.name) }
                override fun onEditTheme(theme: Theme.Custom) { actions.add("edit:" + theme.name) }
                override fun onExportTheme(theme: Theme.Custom) = Unit
            }
            adapter.submit(listOf(ThemeListAdapter.Item.Card(custom), ThemeListAdapter.Item.Card(builtin)),
                null, null, null)
            val holder = adapter.onCreateViewHolder(LinearLayout(ctx), ThemeListAdapter.THEME)
            val caption = (holder.itemView as LinearLayout).getChildAt(1) as android.widget.TextView
            adapter.onBindViewHolder(holder, 0)
            assertEquals("Ocean", caption.text.toString())
            assertTrue(caption.performClick())
            assertTrue(caption.performLongClick())
            assertTrue(holder.itemView.performClick())
            assertTrue((holder.ui as ThemeThumbnailUi).editButton.performClick())
            adapter.onBindViewHolder(holder, 1)
            assertFalse(caption.isClickable)
            assertFalse(caption.isLongClickable)
            assertTrue(holder.itemView.performClick())
            assertEquals(listOf("name:sample-id", "menu:sample-id", "preview:sample-id",
                "edit:sample-id", "preview:" + builtin.name), actions)
        }
    }

    @Test fun galleryUsesTheSameKeyboardAndStripAsDetails() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = androidx.appcompat.view.ContextThemeWrapper(
                instrumentation.targetContext, org.fcitx.fcitx5.android.R.style.Theme_FcitxSettingsTheme
            )
            val themes = listOf(ThemeManager.GradientThemes.first { !it.isDark },
                ThemeManager.GradientThemes.first { it.isDark }, ThemeManager.SceneryThemes.first(),
                ThemeManager.UniverseThemes.first(), PenguinTheme.Light, PenguinTheme.Dark,
                ThemePreset.TransparentDark.deriveCustomNoBackground("gallery-test"))
            for (theme in themes) {
                val appearance = KeyboardAppearance.capture(context, theme, ThemeManager.prefs.keyBorder.getValue())
                val preview = KeyboardPreviewUi(context, theme, appearance.backdrop(context))
                preview.recalculateSize()
                val w = preview.intrinsicWidth
                val h = preview.intrinsicHeight
                preview.root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                preview.root.layout(0, 0, w, h)
                val keyboard = preview.root.allViews
                    .filterIsInstance<org.fcitx.fcitx5.android.input.keyboard.TextKeyboard>().single()
                assertTrue(keyboard.height > 0 && keyboard.width > 0)
                assertEquals(context.getString(org.fcitx.fcitx5.android.R.string.personal_phonetic),
                    keyboard.space.mainText.text.toString())
                assertTrue(preview.root.allViews.any {
                    it is org.fcitx.fcitx5.android.input.candidates.CandidateLabel
                })
                val scale = minOf(340f / w, 240f / h)
                val expected = android.graphics.Bitmap.createBitmap(
                    Math.round(w * scale).coerceAtLeast(1), Math.round(h * scale).coerceAtLeast(1),
                    android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(expected)
                canvas.scale(scale, scale)
                preview.root.draw(canvas)
                val tile = ThemeKeyboardThumbnail.render(context, theme, appearance.backdrop(context), 340, 240)
                assertTrue(theme.name, expected.sameAs(tile))
                expected.recycle()
                tile.recycle()
            }
        }
    }

    @Test fun onlyBuiltInScenesAndPlanetsUseArtworkRenderersByDefault() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            fun deck(theme: Theme) = KeyboardAppearance(theme, KeycapStyle(), true, 0f).backdrop(context)
            for (theme in ThemeManager.SceneryThemes + ThemeManager.LandmarkThemes) {
                assertTrue(theme.name, deck(theme) is SceneryPhoto)
            }
            val plain = ThemePreset.TransparentDark.deriveCustomNoBackground("plain")
            for (theme in ThemeManager.GradientThemes + listOf(PenguinTheme.Light, PenguinTheme.Dark, plain)) {
                val drawable = deck(theme)
                assertFalse(theme.name, drawable is SceneryPhoto || drawable is CelestialBackdrop)
            }
        }
    }

    @Test fun galleryDrawsTheSamePosterAsTheKeyboardWithoutAnAttachedWindow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val poster = android.graphics.Bitmap.createBitmap(96, 64, android.graphics.Bitmap.Config.ARGB_8888)
            poster.eraseColor(android.graphics.Color.MAGENTA)
            val base = KeyboardAppearance(ThemeManager.SceneryThemes.first(), KeycapStyle(), true, 0f)
            val image = base.backdrop(context, poster = poster)
            assertTrue(image is SceneryPhoto)
            val result = android.graphics.Bitmap.createBitmap(240, 120, android.graphics.Bitmap.Config.ARGB_8888)
            image.setBounds(0, 0, result.width, result.height)
            image.draw(android.graphics.Canvas(result))
            assertEquals(android.graphics.Color.MAGENTA, result.getPixel(120, 60))
            poster.recycle()
            result.recycle()
        }
    }

    @Test fun overviewKeepsShortcutsAndSingleColumnInsideTheWindow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = androidx.appcompat.view.ContextThemeWrapper(
                instrumentation.targetContext, org.fcitx.fcitx5.android.R.style.Theme_FcitxSettingsTheme
            )
            val root = GalleryOverview(context)
            val opened = mutableListOf<GallerySection>()
            root.populate({}, {}, {}, {}) { opened.add(it) }
            val density = context.resources.displayMetrics.density
            for ((w, h) in listOf(320 to 480, 640 to 240, 768 to 960)) {
                val width = (w * density).toInt()
                val height = (h * density).toInt()
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, width, height)
                assertFalse(root.canScrollVertically(1))
                val actions = root.allViews.filter { it.isClickable }.toList()
                assertEquals(5 + GallerySection.values().size, actions.size)
                val links = actions.takeLast(GallerySection.values().size)
                val controls = root.getChildAt(0) as LinearLayout
                assertEquals(3, controls.childCount)
                assertEquals(org.fcitx.fcitx5.android.R.id.candidate_bar_background, controls.getChildAt(2).id)
                assertEquals(controls.height - controls.paddingBottom, controls.getChildAt(2).bottom)
                if (w <= h) assertTrue(controls.bottom < root.getChildAt(1).top)
                assertTrue(links.zipWithNext().all { (a, b) ->
                    a.parent === b.parent && a.left == b.left && a.right == b.right && a.bottom <= b.top
                })
                opened.clear()
                actions.forEach { item ->
                    val bounds = android.graphics.Rect(0, 0, item.width, item.height)
                    root.offsetDescendantRectToMyCoords(item, bounds)
                    assertTrue("$w x $h ${item.javaClass.simpleName} $bounds", bounds.width() > 0 && bounds.height() >= (if (h < 280) 36 else 44) * density)
                    assertTrue(android.graphics.Rect(0, 0, width, height).contains(bounds))
                    item.performClick()
                }
                assertEquals(GallerySection.values().toList(), opened)
            }
        }
    }

    @Test fun universeImagesRemainVisibleWhenMotionIsOff() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            for (theme in ThemeManager.UniverseThemes) {
                fun deck(style: KeycapStyle, motion: Boolean = true) =
                    KeyboardAppearance(theme, style, false, 0f).backdrop(context, allowMotion = motion)
                val still = KeycapStyle()
                val animated = still.copy(celestialMotion = true)
                assertFalse((deck(still) as CelestialBackdrop).animate)
                assertFalse((deck(animated, false) as CelestialBackdrop).animate)
                assertTrue((deck(animated) as CelestialBackdrop).animate)
            }
        }
    }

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
                return panel.allViews.filterIsInstance<com.google.android.material.slider.Slider>()
                    .map { Triple(it.contentDescription.toString(), it.valueFrom, it.valueTo) }.toList()
            }
            val builtIn = sliders(ThemeManager.SceneryThemes.first())
            val personal = ThemePreset.TransparentDark.deriveCustomBackground("test", "unused", "unused")
            val expected = buildList {
                add(Triple(context.getString(org.fcitx.fcitx5.android.R.string.cap_roundness), 0f, 100f))
                add(Triple(context.getString(org.fcitx.fcitx5.android.R.string.cap_opacity),
                    KeycapStyle.MIN_OPACITY.toFloat(), 100f))
                add(Triple(context.getString(org.fcitx.fcitx5.android.R.string.keyboard_brightness),
                    KeycapStyle.MIN_BRIGHTNESS.toFloat(), KeycapStyle.MAX_BRIGHTNESS.toFloat()))
            }
            assertEquals(expected, builtIn)
            assertEquals(builtIn, sliders(personal))
        }
    }

    @Test fun resettingBrightnessUpdatesThePreviewWithoutResettingOtherControls() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val ctx = androidx.appcompat.view.ContextThemeWrapper(
                runner.targetContext, org.fcitx.fcitx5.android.R.style.Theme_FcitxSettingsTheme)
            val panel = LinearLayout(ctx)
            val initial = KeycapStyle(brightness = 62, opacity = 81, tone = -16, glass = false)
            var draft = initial
            var rendered: KeycapStyle? = null
            ThemeAdjustmentControls.bind(panel, ThemePreset.MaterialLight, Color.BLACK, Color.GRAY,
                Color.BLUE, mutableListOf(), { draft }, { draft = it }) { rendered = draft }
            val name = ctx.getString(org.fcitx.fcitx5.android.R.string.keyboard_brightness)
            val slider = panel.allViews.filterIsInstance<com.google.android.material.slider.Slider>().last()
            assertEquals(name, slider.contentDescription)
            assertEquals(62f, slider.value, 0f)
            assertEquals(View.VISIBLE, slider.visibility)
            val label = panel.allViews.filterIsInstance<android.widget.TextView>().single { it.text == name }
            assertTrue((label.parent as View).performLongClick())
            assertEquals(initial.copy(brightness = 100), draft)
            assertEquals(draft, rendered)
            assertEquals(100f, slider.value, 0f)
        }
    }

    @Test fun photoChoiceAndWaterOnlyApplyToTheCorrectPresets() {
        val scenes = ThemeManager.SceneryThemes + ThemeManager.LandmarkThemes
        assertTrue(scenes.all { SceneryPhoto.supported(it) })
        assertTrue(ThemeManager.UniverseThemes.none { SceneryPhoto.supported(it) })
        val rivers = setOf("Hutiaoxia", "Sanxia", "Seine", "Thames")
        val water = if (android.os.Build.VERSION.SDK_INT >= 28) rivers + "Putuo" else rivers
        assertEquals(water, scenes.map { it.name }.filter { SceneryPhoto.hasWater(it) }.toSet())
        val moving = water + ThemeManager.UniverseThemes.map { it.name } + ThemeManager.GradientThemes.map { it.name }
        assertEquals(moving, ThemeManager.getAllThemes().filter(ThemeKeyboardThumbnail::hasGalleryMotion)
            .map { it.name }.toSet())
        for (id in listOf("Earth", "Sanxia")) {
            val personal = ThemePreset.TransparentDark.deriveCustomBackground(id, "unused", "unused")
            assertFalse(id, ThemeKeyboardThumbnail.hasGalleryMotion(personal))
        }
        assertFalse(KeycapStyle().celestialMotion)
        assertFalse(KeycapStyle().waterMotion)
    }

    @Test fun galleryClockMovesOnlyTheArtworkAndKeepsThePausedFrame() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val examples = mapOf("Earth" to true, "Aries" to true, "Sanxia" to true, "Everest" to false) +
            ThemeManager.GradientThemes.associate { it.name to true }
        for ((name, moving) in examples) {
            val theme = ThemeManager.BuiltinThemes.single { it.name == name }
            val poster = if (theme in ThemeManager.GradientThemes) null
                else requireNotNull(ThemeSceneryBackdrop.previewBitmap(requireNotNull(theme.backgroundAsset)))
            val style = KeycapStyle(celestialMotion = true, waterMotion = true)
            val scene = KeyboardAppearance(theme, style, true, 0f)
                .backdrop(context, allowMotion = true, poster = poster)
            if (scene is SceneryPhoto) scene.prepareGallery()
            runner.runOnMainSync {
                val themed = androidx.appcompat.view.ContextThemeWrapper(
                    context, org.fcitx.fcitx5.android.R.style.Theme_FcitxSettingsTheme
                )
                // An unattached card only advances when the test supplies a gallery clock tick.
                val card = GallerySceneView(themed, GallerySceneClock())
                val keys = Bitmap.createBitmap(240, 144, Bitmap.Config.ARGB_8888)
                Canvas(keys).drawRect(100f, 50f, 140f, 70f, android.graphics.Paint().apply { color = Color.MAGENTA })
                card.setImageBitmap(keys)
                card.bindScene(scene, 1f / 6f)
                card.measure(View.MeasureSpec.makeMeasureSpec(keys.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(keys.height, View.MeasureSpec.EXACTLY))
                card.layout(0, 0, keys.width, keys.height)
                fun frame(): Bitmap {
                    val bitmap = Bitmap.createBitmap(keys.width, keys.height, Bitmap.Config.ARGB_8888)
                    card.draw(Canvas(bitmap))
                    assertEquals(name, Color.TRANSPARENT, bitmap.getPixel(120, 8))
                    assertEquals(name, Color.MAGENTA, bitmap.getPixel(120, 60))
                    assertEquals(name, 255, Color.alpha(bitmap.getPixel(120, 110)))
                    return bitmap
                }
                card.advance(0L)
                val first = frame()
                card.advance(3000L)
                val later = frame()
                assertEquals(name, moving, !first.sameAs(later))
                card.pause()
                assertFalse(scene.isVisible)
                val paused = frame()
                assertTrue(name, later.sameAs(paused))
                card.clearScene()
                assertNull(scene.callback)
                card.setImageDrawable(null)
                listOf(first, later, paused, keys).forEach { it.recycle() }
            }
        }
    }

    @Test fun spaceCoversDecodeAndRemainDistinct() {
        val sky = ThemeManager.UniverseThemes
        assertEquals(listOf("Earth", "Moon", "Sun", "Mercury", "Venus", "Mars",
            "Jupiter", "Saturn", "Uranus", "Neptune", "Pluto", "Halley"), ThemeManager.SolarThemes.map { it.name })
        assertEquals(12, ThemeManager.ZodiacThemes.size)
        assertEquals(ThemeManager.SolarThemes + ThemeManager.ZodiacThemes, sky)
        assertEquals(GallerySection.Places.ordinal + 1, GallerySection.Universe.ordinal)
        val groups = listOf(ThemeManager.SceneryThemes, ThemeManager.LandmarkThemes, sky)
        assertEquals(listOf(9, 9, 24), groups.map { it.size })
        assertEquals(42, groups.flatten().map { it.name }.distinct().size)
        assertEquals(42, groups.flatten().map { it.backgroundAsset }.distinct().size)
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
