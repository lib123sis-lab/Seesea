/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.core.view.allViews
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.children
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ui.idle.NumberRow
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.fcitx.fcitx5.android.input.picker.PickerLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/** Records the production constraint solver's row bounds before replacing any of its work. */
class KeyRowGeometryTrialTest {
    private data class Span(val left: Int, val right: Int)
    private data class Totals(var rows: Int = 0, var cumulative: Int = 0, var rounded: Int = 0, var guarded: Int = 0)

    @Test fun comparePercentageRulesAgainstRealRowsAcrossSizesAndDirections() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val totals = linkedMapOf<String, Totals>()
        val examples = linkedMapOf<String, String>()
        val missedByGuard = mutableListOf<String>()
        var cases = 0
        var checkedKeys = 0
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val theme = ThemeManager.activeTheme
            val factories = listOf(
                "text" to { ctx: Context -> TextKeyboard(ctx, theme) },
                "nine" to { ctx: Context -> NineKeySentenceKeyboard(ctx, theme) },
                "numeric" to { ctx: Context -> NumberKeyboard(ctx, theme) },
            )
            val sizes = listOf(
                0 to 792, 1216 to 792, 1215 to 792, 1217 to 792, 1205 to 791,
                864 to 438, 420 to 300, 419 to 301, 500 to 300, 81 to 84,
                0 to 792, 1216 to 792,
            )
            for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                val configuration = Configuration(context.resources.configuration)
                val sceneContext = context.createConfigurationContext(configuration)
                for ((name, create) in factories) {
                    val keyboard = create(sceneContext).apply { layoutDirection = direction }
                    val rows = rows(keyboard)
                    disableDirectMeasure(rows)
                    for ((width, height) in sizes) {
                        place(keyboard, width, height)
                        assertTrue("Expected real keyboard rows", rows.isNotEmpty())
                        if (width == 0) continue
                        cases++
                        for ((index, row) in rows.withIndex()) {
                            val keys = row.children.filterIsInstance<KeyView>().toList()
                            assertTrue("Expected a nonempty row", keys.isNotEmpty())
                            checkedKeys += keys.size
                            val actual = keys.map { Span(it.left, it.right) }
                            val widths = keys.map {
                                (it.layoutParams as ConstraintLayout.LayoutParams).matchConstraintPercentWidth
                            }
                            val kind = if (widths.any { it == 0f }) "fill" else "percent"
                            val viewport = if (width == 1216 && height == 792) "vivo" else "matrix"
                            val bucket = "$name-$direction-$viewport-$kind"
                            val total = totals.getOrPut(bucket) { Totals() }
                            total.rows++
                            val cumulative = estimate(row.width, widths, false)
                            val rounded = estimate(row.width, widths, true)
                            if (cumulative == actual) total.cumulative++
                            if (rounded == actual) total.rounded++
                            val guarded = IntArray(keys.size + 1)
                            if (KeyRowEdges.calculate(row.width, widths.toFloatArray(), guarded)) {
                                total.guarded++
                                val guess = keys.indices.map { Span(guarded[it], guarded[it + 1]) }
                                if (guess != actual) missedByGuard += "$bucket row=$index width=$width expected=$actual candidate=$guess"
                            }
                            if (cumulative != actual || rounded != actual) {
                                examples.putIfAbsent(bucket, "row=$index width=$width actual=$actual cumulative=$cumulative rounded=$rounded")
                            }
                        }
                    }
                }
            }
        }
        val result = totals.entries.joinToString("; ") { (group, counts) ->
            "$group=${counts.rows}:${counts.cumulative}:${counts.rounded}:${counts.guarded}"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            instrumentation.addResults(Bundle().apply {
                putString("g61Rows", "viewports=$cases keys=$checkedKeys rows:cumulative:rounded:guarded $result")
                putString("g61RowExamples", examples.entries.joinToString("\n") { (group, example) -> "$group $example" })
            })
        }
        assertEquals(60, cases)
        assertTrue(checkedKeys > 1000)
        assertTrue(missedByGuard.joinToString("\n"), missedByGuard.isEmpty())
    }

    @Test fun actualRowsMatchOriginalGeometryAcrossResizeDensityAndZeroRecovery() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var directRows = 0
        var fallbackRows = 0
        var compared = 0
        val mismatches = mutableListOf<String>()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val theme = ThemeManager.activeTheme
            val factories = listOf<(Context) -> BaseKeyboard>(
                { TextKeyboard(it, theme) }, { NineKeySentenceKeyboard(it, theme) }, { NumberKeyboard(it, theme) },
                { NumberRow(it, theme) }, { ExpandedCandidateLayout.Keyboard(it, theme) },
                { PickerLayout.Keyboard(it, theme, LayoutSwitchKey("ABC", TextKeyboard.Name)) },
            )
            val widths = listOf(0, 1216, 1215, 1217, 864, 420, 0) + (405..433) + (1199..1231) + listOf(0, 1216)
            for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                for (create in factories) {
                    val expected = create(context).apply { layoutDirection = direction }
                    val actual = create(context).apply { layoutDirection = direction }
                    disableDirectMeasure(rows(expected))
                    val actualRows = rows(actual)
                    val usedDirect = actualRows.first().javaClass.getDeclaredField("useDirectLayout").apply {
                        isAccessible = true
                    }
                    for ((i, width) in widths.withIndex()) {
                        val density = if (i in 15..29) KeyboardDensityPolicy.COMPACT else KeyboardDensityPolicy.REGULAR
                        val height = if (width in 1..900) 300 else 792
                        expected.applyDensity(density)
                        actual.applyDensity(density)
                        place(expected, width, height)
                        place(actual, width, height)
                        if (width == 0) continue
                        compared++
                        for (row in actualRows) {
                            if (usedDirect.getBoolean(row)) directRows++ else fallbackRows++
                        }
                        val referenceGeometry = geometry(expected)
                        val actualGeometry = geometry(actual)
                        if (referenceGeometry != actualGeometry && mismatches.size < 20) {
                            val difference = referenceGeometry.zip(actualGeometry).indexOfFirst { (a, b) -> a != b }
                            mismatches += "${actual.javaClass.simpleName} direction=$direction ${width}x$height " +
                                "index=$difference expected=${referenceGeometry.getOrNull(difference)} " +
                                "actual=${actualGeometry.getOrNull(difference)}"
                        }
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            instrumentation.addResults(Bundle().apply {
                putString("g61RealRows", "viewports=$compared directRows=$directRows fallbackRows=$fallbackRows")
            })
        }
        assertTrue(mismatches.joinToString("\n"), mismatches.isEmpty())
        assertTrue("Expected real positive rows to use direct layout", directRows > 0)
        assertTrue("The alternating half-pixel widths should exercise fallback", fallbackRows > 0)
    }

    private fun rows(keyboard: BaseKeyboard) = keyboard.children.filterIsInstance<ViewGroup>()
        .filter { row -> row.children.any { it is KeyView } }.toList()

    private fun disableDirectMeasure(rows: List<ViewGroup>) {
        for (row in rows) {
            row.javaClass.getDeclaredField("directMeasurementEnabled").apply {
                isAccessible = true
                setBoolean(row, false)
            }
        }
    }

    private fun geometry(root: View) = root.allViews.map {
        listOf(it.left, it.top, it.right, it.bottom, it.measuredWidth, it.measuredHeight, it.visibility)
    }.toList()

    private fun estimate(width: Int, fractions: List<Float>, roundEach: Boolean): List<Span> {
        val widths = fractions.map { fraction ->
            val pixels = width * fraction.toDouble()
            if (roundEach) pixels.roundToInt().toDouble() else pixels
        }
        val flexible = fractions.count { it == 0f }
        val free = width - widths.sum()
        var cursor = if (flexible == 0) free / 2 else 0.0
        return widths.mapIndexed { index, pixels ->
            val left = cursor.roundToInt()
            cursor += if (fractions[index] == 0f) free.coerceAtLeast(0.0) / flexible else pixels
            Span(left, cursor.roundToInt())
        }
    }

    private fun place(view: View, width: Int, height: Int) {
        val exactWidth = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val exactHeight = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        view.measure(exactWidth, exactHeight)
        view.layout(0, 0, width, height)
    }
}
