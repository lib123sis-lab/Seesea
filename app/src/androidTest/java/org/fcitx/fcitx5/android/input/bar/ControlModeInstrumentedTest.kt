// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.theme.MascotArtworkView
import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ui.CandidateUi
import org.fcitx.fcitx5.android.input.bar.ui.toolbarCharacter
import org.fcitx.fcitx5.android.input.picker.PickerPageUi
import org.junit.Assert.*
import org.junit.Test

class ControlModeInstrumentedTest {
    @Test fun characterToolbarUsesTheSharedSceneAndKeepsTheDotsUnfilled() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runner.runOnMainSync {
            val context = runner.targetContext
            val character = toolbarCharacter(context)
            assertEquals(MascotArtworkView.Pose.Typing, character.pose)
            assertTrue(character.animateScene && character.useSharedScene)
            assertTrue(character.lifeScenesEnabled && character.requiresInputSession)
            for (preset in listOf(PenguinTheme.Light, PenguinTheme.Dark, org.fcitx.fcitx5.android.data.theme.ThemePreset.MaterialLight)) {
                val palette = Theme.Runtime(preset)
                val words = View(context)
                val ui = CandidateUi(context, palette, words)
                for (accent in listOf(null, 0xff0088ee.toInt())) {
                    palette.update(preset, accent)
                    ui.showTools(true)
                    assertEquals(!ThemeManager.isCharacter(preset), ui.toolbarButton.isSelected)
                    assertEquals(View.VISIBLE, ui.tools.visibility)
                    assertEquals(View.INVISIBLE, words.visibility)
                    assertEquals(context.getString(R.string.i18n_m2_bar_return_candidates), ui.toolbarButton.contentDescription)
                    ui.showTools(false)
                    assertFalse(ui.toolbarButton.isSelected)
                    assertEquals(View.VISIBLE, words.visibility)
                }
            }
        }
    }

    private fun withMode(key: KeyRef, mode: HandleMode, check: (Context) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ctx = instrumentation.targetContext
            val original = KeyBindings.handleMode(ctx, key)
            try {
                assertTrue(KeyBindings.setHandleMode(ctx, key, mode))
                check(ctx)
            } finally {
                assertTrue(KeyBindings.setHandleMode(ctx, key, original))
            }
        }
    }

    @Test fun candidateUpdatesRespectTheSavedArrowMode() {
        for (mode in HandleMode.entries) withMode(KeyRef("bar", "expand"), mode) { context ->
            val ui = CandidateUi(context, ThemeManager.activeTheme, View(context))
            repeat(2) {
                ui.setExpandVisible(false)
                assertFalse(ui.expandButton.isEnabled)
                ui.setExpandVisible(true)
                assertEquals(mode != HandleMode.OFF, ui.expandButton.isEnabled)
                assertEquals(mode == HandleMode.ENABLED, ui.expandButton.alpha == 1f)
                assertEquals(mode == HandleMode.OFF, ui.expandButton.importantForAccessibility ==
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
            }
        }
    }

    @Test fun aRecycledSymbolDoesNotDisableTheNextPage() {
        withMode(KeyRef("symbols", "("), HandleMode.OFF) { context ->
            val ui = PickerPageUi(context, ThemeManager.activeTheme, PickerPageUi.Density.High)
            ui.setItems(listOf("("))
            val first = ui.root.getChildAt(0)
            assertFalse(first.isEnabled)
            ui.setItems(emptyList())
            assertFalse(first.isEnabled)
            ui.setItems(listOf(")"))
            assertTrue(first.isEnabled)
        }
    }

    @Test fun toolbarRecyclingRestoresTheFaceIndependentlyOfTheParentAlpha() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = FrameLayout(instrumentation.targetContext)
            val face = View(view.context)
            view.addView(face)
            ControlGestures.applyMode(view, HandleMode.HIDDEN, face)
            assertTrue(view.isEnabled)
            assertTrue(face.alpha > 0f && face.alpha < 1f / 255)
            ControlGestures.applyMode(view, HandleMode.OFF, face)
            assertFalse(view.isEnabled)
            assertEquals(0f, face.alpha, 0f)
            ControlGestures.applyMode(view, HandleMode.ENABLED, face)
            assertTrue(view.isEnabled)
            assertEquals(1f, face.alpha, 0f)
        }
    }
}
