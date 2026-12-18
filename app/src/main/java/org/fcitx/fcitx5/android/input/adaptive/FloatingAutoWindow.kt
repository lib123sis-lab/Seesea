// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import android.content.Context
import android.os.Build
import android.view.WindowManager

/**
 * Decides whether the current host is likely a split-screen or freeform window.
 *
 * An input method cannot read the target app's task bounds. On Android 11+ the window
 * metrics of the display area are compared with the maximum display metrics; on older
 * versions the configuration width is compared with the tablet's smallest width. Both
 * checks are restricted to tablet-sized screens so phones are never affected.
 */
internal object FloatingAutoWindow {
    private const val MIN_TABLET_WIDTH_DP = 600
    private const val VIEWPORT_RATIO = 0.8f

    fun isWindowedHost(context: Context): Boolean {
        val config = context.resources.configuration
        if (config.smallestScreenWidthDp < MIN_TABLET_WIDTH_DP) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val windowManager = context.getSystemService(WindowManager::class.java)
            if (windowManager != null) {
                val current = windowManager.currentWindowMetrics.bounds
                val maximum = windowManager.maximumWindowMetrics.bounds
                val displayWidth = maximum.width().takeIf { it > 0 }
                    ?: context.resources.displayMetrics.widthPixels
                val displayHeight = maximum.height().takeIf { it > 0 }
                    ?: context.resources.displayMetrics.heightPixels
                if (displayWidth > 0 && displayHeight > 0) {
                    if (current.width() in 1 until (displayWidth * VIEWPORT_RATIO).toInt()) return true
                    if (current.height() in 1 until (displayHeight * VIEWPORT_RATIO).toInt()) return true
                }
            }
        }

        // Pre-R has no display-area metrics. On a tablet, a configuration width that is
        // clearly narrower than the smallest width is the conservative split-screen hint.
        return config.screenWidthDp < config.smallestScreenWidthDp * VIEWPORT_RATIO
    }
}
