/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

class BottomPunctuationLayoutInstrumentedTest {
    @get:Rule val activity = ActivityTestRule(MainActivity::class.java)

    private data class Size(val width: Int, val height: Int)
    private data class Geometry(val layout: List<Int>)

    @Test fun productionLayoutMatchesOriginalAcrossSizeAndStyleChanges() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val source = activity.activity
            val context = source.createConfigurationContext(Configuration(source.resources.configuration).apply {
                densityDpi = 560
                fontScale = 1f
            })
            val theme = ThemeManager.activeTheme
            val appearance = KeyDef.Appearance.AltText("Q", "1", 23f)
            val reference = AltTextKeyView(context, theme, appearance)
            val actual = AltTextKeyView(context, theme, appearance)
            val referenceFace = reference.mainText.parent as ConstraintLayout
            val actualFace = actual.mainText.parent as ConstraintLayout
            val disableBottom = referenceFace.javaClass.getDeclaredMethod(
                "setBottomPunctuation", Boolean::class.javaPrimitiveType,
            ).apply { isAccessible = true }
            val disableTopRight = referenceFace.javaClass.getDeclaredMethod(
                "setTopRightPunctuation", Boolean::class.javaPrimitiveType,
            ).apply { isAccessible = true }
            val directBottom = actualFace.javaClass.getDeclaredField("placedBottomPunctuation").apply {
                isAccessible = true
            }
            val directTopRight = actualFace.javaClass.getDeclaredField("placedTopRightPunctuation").apply {
                isAccessible = true
            }
            val bottom = "applyBottomAltTextPosition"
            val topRight = "applyTopRightAltTextPosition"
            val roomy = Size(240, 360)
            val steps = listOf(
                Triple(bottom, Size(0, 198), false),
                Triple(bottom, roomy, true),
                Triple(bottom, Size(1, 1), false),
                Triple(bottom, roomy, true),
                Triple(bottom, Size(121, 198), null),
                Triple(topRight, roomy, true),
                Triple(topRight, Size(121, 198), null),
                Triple(topRight, Size(1, 1), false),
                Triple(topRight, roomy, true),
                Triple("applyNoAltTextPosition", roomy, false),
                Triple(bottom, roomy, true),
            )
            for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                reference.layoutDirection = direction
                actual.layoutDirection = direction
                var previousStyle: String? = null
                for ((index, step) in steps.withIndex()) {
                    val (style, size, expectedDirect) = step
                    if (style != previousStyle) {
                        AltTextKeyView::class.java.getDeclaredMethod(style).apply {
                            isAccessible = true
                            invoke(reference)
                            invoke(actual)
                        }
                        disableBottom.invoke(referenceFace, false)
                        disableTopRight.invoke(referenceFace, false)
                        previousStyle = style
                    }
                    if (index == 3) {
                        reference.mainText.text = "W"
                        actual.mainText.text = "W"
                    }
                    place(reference, size)
                    place(actual, size)
                    val label = "direction=$direction style=$style size=$size"
                    val didBottom = directBottom.getBoolean(actualFace)
                    val didTopRight = directTopRight.getBoolean(actualFace)
                    assertTrue(label, !didBottom || style == bottom)
                    assertTrue(label, !didTopRight || style == topRight)
                    if (expectedDirect != null) assertEquals(label, expectedDirect, didBottom || didTopRight)
                    assertEquals(label, geometry(referenceFace), geometry(actualFace))
                    if (size.width == 0) continue
                    assertEquals(label, geometry(reference.mainText), geometry(actual.mainText))
                    assertEquals(label, geometry(reference.altText), geometry(actual.altText))
                    assertTrue(label, samePixels(reference.mainText, actual.mainText))
                    assertTrue(label, samePixels(reference.altText, actual.altText))
                }
            }
        }
    }

    @Test fun bottomPlacementMatchesTheRealConstraintLayoutWhenBothLabelsFit() {
        compareDirectPlacement(topRight = false)
    }

    @Test fun topRightPlacementMatchesTheRealConstraintLayoutWhenBothLabelsFit() {
        compareDirectPlacement(topRight = true)
    }

    private fun compareDirectPlacement(topRight: Boolean) {
        var checked = 0
        var deferred = 0
        var productionSpecChecks = 0
        var defaultSpecChecks = 0
        val capturedFallbacks = mutableListOf<String>()
        val differences = mutableListOf<String>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val theme = ThemeManager.activeTheme
            val style = if (topRight) "applyTopRightAltTextPosition" else "applyBottomAltTextPosition"
            val applyStyle = AltTextKeyView::class.java.getDeclaredMethod(style)
                .apply { isAccessible = true }
            val samples = listOf("Q" to "1", "中文" to "！", "WwwW" to "9", "" to "", "،" to "١")
            val sizes = listOf(
                Size(0, 198), Size(1, 1), Size(8, 16), Size(32, 40), Size(58, 96),
                Size(80, 151), Size(121, 198), Size(122, 199), Size(182, 198), Size(486, 198),
            )
            val density = activity.activity.resources.configuration.densityDpi
            val configurations = listOf(1f to density, 1.35f to density, 1f to density * 4 / 5)
            for ((fontScale, densityDpi) in configurations) {
                val config = Configuration(activity.activity.resources.configuration).apply {
                    this.fontScale = fontScale
                    this.densityDpi = densityDpi
                }
                val context = activity.activity.createConfigurationContext(config)
                for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                    for ((main, alt) in samples) {
                        val appearance = KeyDef.Appearance.AltText(main, alt, 23f)
                        val reference = AltTextKeyView(context, theme, appearance).apply { applyStyle.invoke(this) }
                        val twin = AltTextKeyView(context, theme, appearance).apply { applyStyle.invoke(this) }
                        val oracle = reference.mainText.parent as ConstraintLayout
                        oracle.javaClass.getDeclaredMethod("setBottomPunctuation", Boolean::class.javaPrimitiveType)
                            .apply { isAccessible = true }
                            .invoke(oracle, false)
                        oracle.javaClass.getDeclaredMethod("setTopRightPunctuation", Boolean::class.javaPrimitiveType)
                            .apply { isAccessible = true }
                            .invoke(oracle, false)
                        oracle.layoutDirection = direction
                        val original = twin.mainText.parent as ConstraintLayout
                        val candidate = Candidate(context, original, twin.mainText, twin.altText, topRight)
                        candidate.layoutDirection = direction
                        for ((index, size) in (sizes + listOf(Size(0, 198), Size(121, 198))).withIndex()) {
                            if (index == sizes.size + 1) {
                                reference.mainText.setText("W")
                                twin.mainText.setText("W")
                                reference.altText.setText("9")
                                twin.altText.setText("9")
                            }
                            for (child in listOf(oracle, reference.mainText, reference.altText)) child.forceLayout()
                            place(oracle, size)
                            val capturedSpec = main == "Q" && size == Size(121, 198)
                            val fallback = candidate.placeIfLabelsFit(size)
                            if (fallback != null) {
                                deferred++
                                if (capturedSpec) {
                                    capturedFallbacks += "font=$fontScale density=$densityDpi dir=$direction updated=${index > sizes.size}: $fallback"
                                }
                                continue
                            }
                            if (capturedSpec) {
                                productionSpecChecks++
                                if (fontScale == 1f && densityDpi == density) defaultSpecChecks++
                            }
                            checked++
                            val expected = listOf(geometry(reference.mainText), geometry(reference.altText))
                            val actual = listOf(geometry(twin.mainText), geometry(twin.altText))
                            if (expected != actual) {
                                differences += "$size dir=$direction font=$fontScale input=$main/$alt expected=$expected actual=$actual"
                            } else if (!samePixels(reference.mainText, twin.mainText) ||
                                !samePixels(reference.altText, twin.altText)
                            ) {
                                differences += "$size dir=$direction font=$fontScale input=$main/$alt has a rendered glyph mismatch"
                            }
                        }
                    }
                }
            }
        }
        val summary = "checked=$checked deferred=$deferred captured121x198=$productionSpecChecks default121x198=$defaultSpecChecks mismatches=${differences.size}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            InstrumentationRegistry.getInstrumentation().addResults(Bundle().apply {
                val key = if (topRight) "g61TopRight" else "g61Bottom"
                putString("${key}Trial", summary)
                putString("${key}Fallbacks", capturedFallbacks.joinToString(" | "))
            })
        }
        assertEquals("The default 121x198 path must be exercised before and after text changes", 4, defaultSpecChecks)
        assertTrue("Unsupported narrow and zero dimensions must remain on the original solver", deferred > 0)
        assertEquals(differences.take(16).joinToString("\n"), 0, differences.size)
    }

    private class Candidate(
        context: Context,
        original: ConstraintLayout,
        private val main: AutoScaleTextView,
        private val alt: AutoScaleTextView,
        private val topRight: Boolean,
    ) : FrameLayout(context) {
        private val mainMargins = main.layoutParams as ConstraintLayout.LayoutParams
        private val altMargins = alt.layoutParams as ConstraintLayout.LayoutParams
        private var altTop = 0

        init {
            setPadding(original.paddingLeft, original.paddingTop, original.paddingRight, original.paddingBottom)
            original.removeView(main)
            original.removeView(alt)
            addView(main)
            addView(alt)
        }

        fun placeIfLabelsFit(size: Size): String? {
            val innerWidth = size.width - paddingLeft - paddingRight
            val innerHeight = size.height - paddingTop - paddingBottom
            val altWidth = innerWidth - altMargins.leftMargin - altMargins.rightMargin
            if (innerWidth <= 0 || innerHeight <= 0 || altWidth <= 0) return "no content room"
            val altHeight = if (topRight) innerHeight - altMargins.topMargin else innerHeight
            if (altHeight <= 0) return "no vertical room for the alternate text"
            alt.measure(atMost(altWidth), atMost(altHeight))
            altTop = if (topRight) paddingTop + altMargins.topMargin
                else paddingTop + innerHeight - altMargins.bottomMargin - alt.measuredHeight
            val mainBottom = if (topRight) paddingTop + innerHeight else altTop
            val mainSpace = mainBottom - paddingTop - mainMargins.topMargin
            if (mainSpace <= 0) return "no vertical room for the main text"
            main.measure(atMost(innerWidth), atMost(mainSpace))
            if (main.measuredWidth >= innerWidth || main.measuredHeight >= mainSpace ||
                alt.measuredWidth >= altWidth || alt.measuredHeight >= altHeight
            ) return "label reached a constraint (main=${main.measuredWidth}x${main.measuredHeight}/${innerWidth}x$mainSpace)"
            place(this, size)
            return null
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val innerWidth = width - paddingLeft - paddingRight
            val altAvailable = innerWidth - altMargins.leftMargin - altMargins.rightMargin
            val mainStart = paddingTop + mainMargins.topMargin
            val mainBottom = if (topRight) height - paddingBottom else altTop
            val mainTop = mainStart + ((mainBottom - mainStart - main.measuredHeight) * 0.5f).roundToInt()
            val mainLeft = paddingLeft + ((innerWidth - main.measuredWidth) * 0.5f).roundToInt()
            val altSlack = altAvailable - alt.measuredWidth
            val altLeft = paddingLeft + altMargins.leftMargin +
                (if (topRight) altSlack else (altSlack * 0.5f).roundToInt())
            main.layout(mainLeft, mainTop, mainLeft + main.measuredWidth, mainTop + main.measuredHeight)
            alt.layout(altLeft, altTop, altLeft + alt.measuredWidth, altTop + alt.measuredHeight)
        }
    }

    companion object {
        private fun exact(value: Int) = View.MeasureSpec.makeMeasureSpec(value, View.MeasureSpec.EXACTLY)
        private fun atMost(value: Int) = View.MeasureSpec.makeMeasureSpec(value, View.MeasureSpec.AT_MOST)

        private fun place(view: View, size: Size) {
            view.measure(exact(size.width), exact(size.height))
            view.layout(0, 0, size.width, size.height)
        }

        private fun geometry(view: View) = Geometry(listOf(
            view.measuredWidth, view.measuredHeight, view.left, view.top, view.right, view.bottom, view.visibility,
        ))

        private fun samePixels(expected: View, actual: View): Boolean {
            if (expected.width == 0 || expected.height == 0) return true
            val a = Bitmap.createBitmap(expected.width, expected.height, Bitmap.Config.ARGB_8888)
            val b = Bitmap.createBitmap(actual.width, actual.height, Bitmap.Config.ARGB_8888)
            return try {
                expected.draw(Canvas(a))
                actual.draw(Canvas(b))
                a.sameAs(b)
            } finally {
                a.recycle()
                b.recycle()
            }
        }
    }
}
