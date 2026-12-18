/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

/**
 * G72/G80: geometry of the nine-key preview row inside the IME window.
 *
 * The row is constrained `above(keyboardView)` (see `InputView`), therefore its bottom edge *is*
 * the keyboard top edge and its top edge is `keyboardTop - height`. When the text wraps the row
 * grows upwards with `wrap_content`, the window is measured taller than the keyboard, and the row
 * ends up painted over the host app (and over the candidate bar, which sits at the keyboard top).
 * That is the long-run screenshot in G72/G80 (and why G72's spec says "max 1 line + ellipsis").
 *
 * The clamp is expressed as a rectangle fit rather than an offset, so it holds for both layout
 * modes:
 *
 * ```
 * band   = max(keyboardTop, 0)            // room between window top and keyboard top
 * height = min(desiredHeight, band)       // never taller than the room
 * top    = max(band - height, 0)          // never above the window top
 * ```
 *
 * With the single-line row (`PreeditUi` sets `maxLines = 1` + END ellipsis) `height` already fits
 * and the clamp is a no-op; it only bites for a stale multi-line layout or an extreme font scale.
 * Kept as pure Kotlin so the arithmetic is JVM-tested — the actual measure/layout pass is not
 * available on the JVM and is verified on device instead.
 */
internal data class PreeditRowBounds(val top: Int, val height: Int)

internal object PreeditStripGeometry {

    fun fit(desiredHeight: Int, keyboardTop: Int): PreeditRowBounds {
        val band = keyboardTop.coerceAtLeast(0)
        val height = desiredHeight.coerceIn(0, band)
        return PreeditRowBounds((band - height).coerceAtLeast(0), height)
    }
}
