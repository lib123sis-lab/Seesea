// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.content.Context
import android.content.res.Configuration
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.handwriting.InkPad
import org.fcitx.fcitx5.android.input.keyboard.AltTextKeyView
import org.fcitx.fcitx5.android.input.keyboard.BaseKeyboard
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.keyboard.NumberKeyboard
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.input.keyboard.ImageKeyView
import org.fcitx.fcitx5.android.input.keyboard.ImageTextKeyView
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.KeyView
import org.fcitx.fcitx5.android.input.keyboard.TextKeyView
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runners.model.Statement

/** Normal layout regression plus an explicitly opt-in, device-falsified experiment. */
class InputViewZeroMeasureInstrumentedTest {
    private val activityRule = ActivityTestRule(MainActivity::class.java)
    @get:Rule val rules: TestRule = RuleChain.outerRule(TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                // Gate before ActivityTestRule so default runs do not open an Activity for the
                // three deliberately falsified, opt-in-only experiments.
                if (description.methodName.startsWith("optInFalsifiedShortcut_")) requireUnsafeExperiment()
                base.evaluate()
            }
        }
    }).around(activityRule)

    private class Layout(context: Context, val fast: Boolean) : ConstraintLayout(context) {
        var constraintMeasures = 0
        var skipped = 0
        private var previousWasExactZero = false
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val exactZero = widthMeasureSpec == View.MeasureSpec.EXACTLY && heightMeasureSpec == View.MeasureSpec.EXACTLY
            val skip = fast && exactZero && previousWasExactZero
            previousWasExactZero = exactZero
            if (skip) {
                skipped++
                setMeasuredDimension(0, 0)
            } else {
                constraintMeasures++
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
    }
    private data class Scene(val root: Layout, val bar: View, val keyboard: FrameLayout, val key: TextKeyView, val ink: InkPad)

    private fun scene(context: Context, fast: Boolean): Scene {
        val root = Layout(context, fast)
        val bar = View(context).apply { id = View.generateViewId() }
        root.addView(bar, ConstraintLayout.LayoutParams(0, 48).apply {
            startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            topToTop = ConstraintLayout.LayoutParams.PARENT_ID
        })
        val keyboard = FrameLayout(context).apply { id = View.generateViewId() }
        root.addView(keyboard, ConstraintLayout.LayoutParams(0, 0).apply {
            startToStart = ConstraintLayout.LayoutParams.PARENT_ID
            endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
            topToBottom = bar.id
            bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
        })
        val key = TextKeyView(context, ThemeManager.activeTheme, KeyDef.Appearance.Text("Q", 18f)).apply {
            layoutMarginLeft = 0.2f
        }
        keyboard.addView(key, FrameLayout.LayoutParams(120, 100))
        val ink = InkPad(context) {}.apply { visibility = View.GONE }
        keyboard.addView(ink, FrameLayout.LayoutParams(-1, -1))
        return Scene(root, bar, keyboard, key, ink)
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    private fun place(scene: Scene, width: Int, height: Int) {
        scene.root.measure(exact(width), exact(height))
        scene.root.layout(0, 0, width, height)
    }
    private fun geometry(scene: Scene): List<Int> = listOf(
        scene.root.measuredWidth, scene.root.measuredHeight,
        scene.keyboard.left, scene.keyboard.top, scene.keyboard.width, scene.keyboard.height,
        scene.key.left, scene.key.top, scene.key.width, scene.key.height,
        scene.key.mainText.left, scene.key.mainText.top, scene.key.mainText.width, scene.key.mainText.height,
        scene.ink.width, scene.ink.height,
    )

    private fun requireUnsafeExperiment() {
        assumeTrue(
            "The second-zero shortcut was falsified on device; set g61_unsafe_zero_skip=true only to reproduce it",
            InstrumentationRegistry.getArguments().getString("g61_unsafe_zero_skip") == "true",
        )
    }

    @Test fun normalConstraintLayoutRetainsGeometryAcrossZeroSizesAndOverlay() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val scene = scene(activityRule.activity, false)
            place(scene, 0, 0)
            scene.keyboard.layoutParams = (scene.keyboard.layoutParams as ConstraintLayout.LayoutParams).apply {
                topToBottom = ConstraintLayout.LayoutParams.UNSET
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
            }
            scene.root.requestLayout()
            place(scene, 0, 0)
            for ((width, height) in listOf(1216 to 2493, 840 to 600, 320 to 240)) {
                place(scene, width, height)
                assertEquals(width, scene.root.measuredWidth)
                assertEquals(height, scene.root.measuredHeight)
                assertEquals(0, scene.keyboard.top)
                assertTrue("Keyboard and key must be laid out", scene.keyboard.width > 0 && scene.key.width > 0)
                assertTrue("Expanded touch key must retain a visible appearance", scene.key.bounds.width() > 0)
            }
            scene.ink.visibility = View.VISIBLE
            place(scene, 840, 600)
            assertEquals(scene.keyboard.width, scene.ink.width)
            assertEquals(scene.keyboard.height, scene.ink.height)
            val now = android.os.SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 20f, 20f, 0)
            val up = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, 30f, 30f, 0)
            scene.ink.dispatchTouchEvent(down); scene.ink.dispatchTouchEvent(up)
            down.recycle(); up.recycle()
            assertTrue(scene.ink.hasInk())
            scene.ink.visibility = View.GONE
            place(scene, 840, 600)
            assertTrue(scene.key.isClickable)
            assertSame(scene.keyboard, scene.key.parent)
        }
    }

    @Test fun keyDecorSkipsZeroWidthAndRecoversAcrossWidthAndContentChanges() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val theme = ThemeManager.activeTheme
            val defs = listOf<(Context) -> KeyView>(
                { TextKeyView(it, theme, KeyDef.Appearance.Text("Q", 18f)) },
                { AltTextKeyView(it, theme, KeyDef.Appearance.AltText("Q", "1", 18f)) },
                { ImageKeyView(it, theme, KeyDef.Appearance.Image(R.drawable.ic_baseline_backspace_24)) },
                { ImageTextKeyView(it, theme, KeyDef.Appearance.ImageText("Q", 18f, src = R.drawable.ic_baseline_backspace_24)) },
            )
            for (make in defs) {
                val reference = make(activity)
                val experiment = make(activity)
                reference.layoutMarginLeft = 0.2f
                experiment.layoutMarginLeft = 0.2f

                placeKey(experiment, 0, 198)
                experiment.requestLayout()
                placeKey(experiment, 0, 198)
                assertEquals(0, experiment.measuredWidth)
                assertEquals(198, experiment.measuredHeight)
                assertEquals(0, experiment.bounds.width())
                // A cold decorative pass must avoid measuring any label or icon.
                assertTrue(keyChildren(experiment).drop(2).all { it.measuredHeight == 0 })
                for ((width, height) in listOf(122 to 198, 58 to 96, 122 to 198)) {
                    placeKey(reference, width, height)
                    placeKey(experiment, width, height)
                    assertEquals(keyGeometry(reference), keyGeometry(experiment))
                    assertEquals(reference.bounds, experiment.bounds)
                    assertTrue(experiment.bounds.width() > 0)
                    placeKey(experiment, 0, height)
                }
                val landscape = Configuration(activity.resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                }
                for (key in listOf(reference, experiment)) {
                    key.dispatchConfigurationChanged(landscape)
                    if (key is TextKeyView) key.mainText.text = "设定"
                }
                placeKey(experiment, 0, 120)
                placeKey(reference, 122, 120)
                placeKey(experiment, 122, 120)
                assertEquals(keyGeometry(reference), keyGeometry(experiment))
                assertEquals(reference.bounds, experiment.bounds)
            }
        }
    }

    @Test fun keyboardRowsRecoverGeometryAndTouchAfterExactZeroWidth() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = activityRule.activity
            val theme = ThemeManager.activeTheme
            val constructors = listOf<(Context) -> BaseKeyboard>(
                { TextKeyboard(it, theme) }, { NineKeySentenceKeyboard(it, theme) }, { NumberKeyboard(it, theme) },
            )
            for (create in constructors) {
                val reference = create(activity)
                val experiment = create(activity)
                val host = FrameLayout(activity)
                activity.addContentView(host, ViewGroup.LayoutParams(1216, 792))
                host.addView(reference)
                host.addView(experiment)
                try {
                    val keys = keyChildren(experiment).filterIsInstance<KeyView>()
                    assertTrue(keys.isNotEmpty())
                    placeView(experiment, 0, 792)
                    assertTrue("Zero-width rows should defer their key measurement", keys.all { it.measuredHeight == 0 })
                    experiment.requestLayout()
                    placeView(experiment, 0, 792)
                    assertTrue(keys.all { it.measuredHeight == 0 })

                    for ((width, height) in listOf(1216 to 792, 420 to 300, 420 to 300, 1216 to 792)) {
                        placeView(reference, width, height)
                        placeView(experiment, width, height)
                        val keyboard = experiment.javaClass.simpleName
                        assertEquals("$keyboard geometry at ${width}x$height", keyGeometry(reference), keyGeometry(experiment))
                        assertTrue("$keyboard has a visible key", keys.any { it.width > 0 && it.height > 0 })
                        val expectedActions = tapKeyboardCenterKey(reference)
                        assertTrue("$keyboard must dispatch a key action", expectedActions.isNotEmpty())
                        assertEquals(expectedActions, tapKeyboardCenterKey(experiment))
                        placeView(experiment, 0, height)
                    }
                } finally {
                    (host.parent as? ViewGroup)?.removeView(host)
                }
            }
        }
    }

    private fun tapKeyboardCenterKey(keyboard: BaseKeyboard): List<String> {
        val actions = mutableListOf<String>()
        keyboard.keyActionListener = KeyActionListener { action: KeyAction, _ -> actions.add(action.toString()) }
        val children = keyChildren(keyboard).filterIsInstance<KeyView>()
        val key = children[2]
        val origin = IntArray(2)
        keyboard.getLocationInWindow(origin)
        key.updateBounds()
        val x = key.bounds.exactCenterX() - origin[0]
        val y = key.bounds.exactCenterY() - origin[1]
        val time = android.os.SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(time, time, action, x, y, 0)
            try { keyboard.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        return actions
    }

    private fun placeView(view: View, width: Int, height: Int) {
        view.measure(exact(width), exact(height))
        view.layout(0, 0, width, height)
    }

    private fun placeKey(key: KeyView, width: Int, height: Int) {
        key.measure(exact(width), exact(height))
        key.layout(0, 0, width, height)
    }

    private fun keyChildren(view: View): List<View> {
        if (view !is ViewGroup) return listOf(view)
        return listOf(view) + (0 until view.childCount).flatMap { keyChildren(view.getChildAt(it)) }
    }

    private fun keyGeometry(view: View): List<List<Int>> = keyChildren(view).map {
        listOf(it.left, it.top, it.width, it.height, it.measuredWidth, it.measuredHeight, it.visibility)
    }

    // Falsified on vivo (172D). These comparisons are retained solely for deliberate reproduction;
    // they must not enter the default regression matrix or the production measure path.
    @Test fun optInFalsifiedShortcut_exactZeroThenRealSizes() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            assertEquals(View.MeasureSpec.EXACTLY, exact(0))
            val mixed = Layout(activityRule.activity, true)
            mixed.measure(exact(0), exact(100))
            mixed.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.AT_MOST), exact(0))
            assertEquals(2, mixed.constraintMeasures)
            val baseline = scene(activityRule.activity, false)
            val optimized = scene(activityRule.activity, true)
            place(baseline, 0, 0); place(optimized, 0, 0)
            // A real hierarchy change between zero passes must also survive the experiment.
            for (scene in listOf(baseline, optimized)) {
                scene.key.layoutMarginLeft = 0.3f
                scene.key.layoutParams = scene.key.layoutParams.apply { width = 140 }
            }
            // Force a second zero pass just like the observed cold startup.
            baseline.root.requestLayout(); optimized.root.requestLayout()
            place(baseline, 0, 0); place(optimized, 0, 0)
            assertEquals(1, optimized.root.skipped)
            assertEquals(1, optimized.root.constraintMeasures)
            for ((width, height) in listOf(1216 to 2493, 840 to 600, 1216 to 1600)) {
                place(baseline, width, height); place(optimized, width, height)
                assertTrue("First real-size measure must lay out keyboard and key", baseline.keyboard.width > 0 && baseline.key.width > 0)
                assertEquals(geometry(baseline), geometry(optimized))
                assertEquals(baseline.key.bounds, optimized.key.bounds)
            }
            assertEquals(4, optimized.root.constraintMeasures)
            // A previously laid-out surface can also pass through zero and recover at the same
            // size; changing MeasureSpecs itself must cause the real solver to run again.
            place(baseline, 0, 0); place(optimized, 0, 0)
            place(baseline, 1216, 1600); place(optimized, 1216, 1600)
            assertEquals(geometry(baseline), geometry(optimized))
            assertEquals(6, optimized.root.constraintMeasures)
            // Representative G16 layering: the real ink pad covers the key area, then returns to it.
            baseline.ink.visibility = View.VISIBLE; optimized.ink.visibility = View.VISIBLE
            place(baseline, 840, 600); place(optimized, 840, 600)
            assertEquals(geometry(baseline), geometry(optimized))
            assertTrue(optimized.ink.width > 0 && optimized.ink.height > 0)
            val now = android.os.SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 20f, 20f, 0)
            val up = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, 30f, 30f, 0)
            optimized.ink.dispatchTouchEvent(down); optimized.ink.dispatchTouchEvent(up)
            down.recycle(); up.recycle()
            assertTrue(optimized.ink.hasInk())
            baseline.ink.visibility = View.GONE; optimized.ink.visibility = View.GONE
            place(baseline, 840, 600); place(optimized, 840, 600)
            assertEquals(geometry(baseline), geometry(optimized))
            assertTrue(optimized.key.isClickable)
            assertSame(optimized.keyboard, optimized.key.parent)
        }
    }

    @Test fun optInFalsifiedShortcut_changedDirectChildConstraints() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val baseline = scene(activityRule.activity, false)
            val experiment = scene(activityRule.activity, true)
            place(baseline, 0, 0); place(experiment, 0, 0)
            for (scene in listOf(baseline, experiment)) {
                scene.keyboard.layoutParams = (scene.keyboard.layoutParams as ConstraintLayout.LayoutParams).apply {
                    topToBottom = ConstraintLayout.LayoutParams.UNSET
                    topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                }
                scene.root.requestLayout()
            }
            place(baseline, 0, 0); place(experiment, 0, 0)
            assertEquals(1, experiment.root.skipped)
            place(baseline, 1216, 2493); place(experiment, 1216, 2493)
            assertEquals("The baseline must use the new top constraint", 0, baseline.keyboard.top)
            assertTrue(baseline.keyboard.width > 0 && baseline.key.width > 0)
            assertEquals("Skipping a zero pass must not lose a changed direct constraint", geometry(baseline), geometry(experiment))
        }
    }

    @Test fun optInFalsifiedShortcut_directChildVisibilityChange() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val baseline = scene(activityRule.activity, false)
            val experiment = scene(activityRule.activity, true)
            place(baseline, 0, 0); place(experiment, 0, 0)
            baseline.bar.visibility = View.GONE
            experiment.bar.visibility = View.GONE
            baseline.root.requestLayout(); experiment.root.requestLayout()
            place(baseline, 0, 0); place(experiment, 0, 0)
            assertEquals(1, experiment.root.skipped)
            place(baseline, 840, 600); place(experiment, 840, 600)
            assertEquals("Gone bar must no longer occupy keyboard height", 0, baseline.keyboard.top)
            assertTrue(baseline.keyboard.width > 0 && baseline.key.width > 0)
            assertEquals("Skipping a zero pass must not lose a visibility change", geometry(baseline), geometry(experiment))
        }
    }
}
