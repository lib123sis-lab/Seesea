// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import android.content.Context
import android.os.Build
import android.view.WindowManager

/**
 * Only report a constrained display area exposed to the IME. The keyboard's own height
 * changes with its layout and must never be treated as the target application's height.
 */
internal object FloatingAutoWindow {
    private const val MIN_TABLET_WIDTH_DP = 600
    fun constrained(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Boolean {
        // A rotation can momentarily pair new metrics with old maximum bounds.
        if (width !in 1..maxWidth || height !in 1..maxHeight) return false
        return width * 5L < maxWidth * 4L || height * 5L < maxHeight * 4L
    }

    fun legacyTabletWindow(widthDp: Int, smallestDp: Int): Boolean =
        smallestDp >= MIN_TABLET_WIDTH_DP && widthDp > 0 && widthDp * 5L < smallestDp * 4L

    fun isWindowedHost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            val config = context.resources.configuration
            return legacyTabletWindow(config.screenWidthDp, config.smallestScreenWidthDp)
        }
        return try {
            val manager = context.getSystemService(WindowManager::class.java) ?: return false
            val current = manager.currentWindowMetrics.bounds
            val maximum = manager.maximumWindowMetrics.bounds
            constrained(current.width(), current.height(), maximum.width(), maximum.height())
        } catch (_: RuntimeException) {
            // Some vendor IME contexts have no live display during an activity transition.
            false
        }
    }
}
