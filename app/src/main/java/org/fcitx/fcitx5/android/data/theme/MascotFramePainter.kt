// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import org.fcitx.fcitx5.android.data.theme.MascotArtworkView.Pose

/** One painter per view to keep mutable scratch buffers local and reuse them across frames. */
internal class MascotFramePainter(private val view: View, private val nudgeOffsetPx: () -> Float) {
    private val paint = Paint()
    private val target = RectF()
    private val srcRect = Rect()
    private var refWidth = 0
    private var refHeight = 0
    private var refFamily = -1

    /**
     * The standing pose is the single size reference, measured on its painted pixels so the
     * transparent margins of the atlas frame cannot make the idle character look larger than a
     * tap reaction. Cached per character family.
     */
    fun ensureReference(choice: Int) {
        if (refFamily == choice && refWidth > 0 && refHeight > 0) return
        val art = MascotAtlasCache[choice]
        val standing = art?.frames?.get(Pose.Standing)
        if (art != null && standing != null) {
            val painted = ArtworkBounds.of(art.bitmap, standing)
            if (painted.width() > 0 && painted.height() > 0) {
                refWidth = painted.width()
                refHeight = painted.height()
                refFamily = choice
            }
        }
    }

    /**
     * Draws one frame on the shared painted-pixel basis.
     *
     * With [heightNormalized] (tap and tool frames) the painted box is scaled so its height equals
     * the standing stance height and its bottom edge sits on the stance baseline; the idle pose
     * keeps the same px-per-source scale. Either way the measured box is the painted one, so
     * transparent margins can neither shrink nor enlarge the character.
     */
    fun drawPaintedFrame(
        canvas: Canvas,
        bitmap: Bitmap,
        frame: Rect,
        alpha: Int = 255,
        breath: Float = 1f,
        trimmed: Boolean = false,
        filter: Boolean = true,
        heightNormalized: Boolean = false
    ) {
        val width = view.width
        val height = view.height
        val paddingLeft = view.paddingLeft
        val paddingRight = view.paddingRight
        val paddingTop = view.paddingTop
        val paddingBottom = view.paddingBottom
        val aw = (width - paddingLeft - paddingRight).toFloat()
        val ah = (height - paddingTop - paddingBottom).toFloat()
        if (aw <= 0f || ah <= 0f) return
        val painted = if (trimmed) frame else ArtworkBounds.of(bitmap, frame)
        val pw = painted.width().toFloat()
        val ph = painted.height().toFloat()
        if (pw <= 0f || ph <= 0f) return
        val refW = if (refWidth > 0) refWidth else painted.width()
        val refH = if (refHeight > 0) refHeight else painted.height()
        val stance = minOf(aw / refW.coerceAtLeast(1), ah / refH.coerceAtLeast(1)) * breath
        if (stance <= 0f) return
        val boxHeight = refH * stance
        var fit = if (heightNormalized) boxHeight / ph else stance
        if (pw * fit > aw || ph * fit > ah) fit = minOf(aw / pw, ah / ph)
        val w = pw * fit
        val h = ph * fit
        val nudge = nudgeOffsetPx()
        val requestedTop = if (heightNormalized) {
            // Keep the stance box centred and rest the frame on its bottom edge.
            paddingTop + (ah + boxHeight) / 2f - h + nudge
        } else {
            paddingTop + (ah - h) / 2f + nudge
        }
        val top = MascotMotionPolicy.fitTop(requestedTop, paddingTop, ah, h)
        target.set(
            paddingLeft + (aw - w) / 2f,
            top,
            paddingLeft + (aw + w) / 2f,
            top + h
        )
        srcRect.set(painted)
        paint.isFilterBitmap = filter
        paint.alpha = alpha
        canvas.drawBitmap(bitmap, srcRect, target, paint)
        paint.alpha = 255
    }
}
