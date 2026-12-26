// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.content.res.Configuration
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing
import splitties.dimensions.dp
import kotlin.math.roundToInt

/** Geometry before each host reserves its own candidate strip, handles and system insets. */
internal object KeyboardSizing {
    private const val MAX_DRAG_VIEWPORT_SHARE = .62f
    private const val MIN_DRAG_KEYS_DP = 120

    class Result(val baselinePx: Int, val size: KeyboardViewportSizing.Size)

    /** Settings shows the docked layout. Floating size and live drag belong to an input session. */
    fun preview(context: Context): KeyboardViewportSizing.Size {
        val resources = context.resources
        val metrics = resources.displayMetrics
        val height = KeyboardViewportSizing.viewportHeightPx(
            true, 0, context.dp(resources.configuration.screenHeightDp), metrics.heightPixels
        )
        return resolve(context, metrics.widthPixels, height).size
    }

    fun resolve(
        context: Context, widthPx: Int, heightPx: Int, floating: Boolean = false,
        liveRatio: Float? = null
    ): Result {
        val metrics = context.resources.displayMetrics
        val config = context.resources.configuration
        val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        val prefs = AppPrefs.getInstance().keyboard
        val percent = if (landscape) prefs.keyboardHeightPercentLandscape else prefs.keyboardHeightPercent
        val side = if (landscape) prefs.keyboardSidePaddingLandscape else prefs.keyboardSidePadding
        val bottom = if (landscape) prefs.keyboardBottomPaddingLandscape else prefs.keyboardBottomPadding
        return measure(
            metrics.widthPixels, metrics.heightPixels, metrics.density, config.screenWidthDp, config.screenHeightDp,
            widthPx, heightPx, config.fontScale, InputToolPreferences.keyboardHeightScale(context),
            percent.getValue(), context.dp(side.getValue()), context.dp(bottom.getValue()),
            if (floating) KeyboardHeightDragPolicy.DEFAULT_RATIO
            else liveRatio ?: InputToolPreferences.keyboardHeightDragRatio(context), floating
        )
    }

    fun measure(
        displayWidth: Int, displayHeight: Int, density: Float, configWidthDp: Int, configHeightDp: Int,
        widthPx: Int, heightPx: Int, fontScale: Float, tier: Float, percent: Int,
        sidePx: Int, bottomPx: Int, drag: Float, floating: Boolean
    ): Result {
        // Standard preserves the user's portrait/landscape percentage. Only explicit tiers
        // use a width cap. The percentage still bounds the result on a short landscape display.
        val requested = percent * fontScale.coerceIn(1f, 1.25f)
        val adjusted = if (tier == KeyboardHeightPolicy.SCALE_DEFAULT || displayHeight <= 0) requested else {
            val dpWidth = configWidthDp.takeIf { it > 0 } ?: (displayWidth / density).roundToInt()
            val tierPx = (KeyboardHeightPolicy.heightDp(dpWidth, tier) * density).roundToInt()
            minOf(requested, tierPx * 100f / displayHeight)
        }
        val auto = KeyboardViewportSizing.resolve(
            displayWidth, widthPx, (configWidthDp * density).toInt(),
            displayHeight, (configHeightDp * density).toInt(), adjusted.roundToInt().coerceIn(10, 90),
            sidePx, bottomPx, heightPx, density
        )
        val base = if (floating) KeyboardViewportSizing.manualCompact(auto, widthPx) else auto
        val baseline = base.keyboardHeightPx
        if (floating || drag == KeyboardHeightDragPolicy.DEFAULT_RATIO) return Result(baseline, base)
        // Never include last frame's drag in the next gesture's starting height.
        val viewport = heightPx.takeIf { it > 0 } ?: displayHeight
        val max = (viewport * MAX_DRAG_VIEWPORT_SHARE).toInt().coerceAtLeast(baseline)
        val min = (MIN_DRAG_KEYS_DP * density).roundToInt().coerceAtMost(max)
        val height = KeyboardHeightDragPolicy.heightPx(baseline, drag, min, max)
        return Result(baseline, base.withKeyboardHeight(height))
    }
}
