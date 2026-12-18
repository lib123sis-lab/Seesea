// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/** Preserve the last measured page through zero-size layouts during rotation. */
internal class InkGeometryState {
    private var pageWidth = 0f
    private var pageHeight = 0f
    private var scale = 0f

    fun resize(width: Int, height: Int, inset: Int, density: Float): Pair<Float, Float>? {
        if (width <= 0 || height <= 0 || density <= 0f) return null
        val w = width / density
        val h = (height + inset) / density
        val change = if (pageWidth > 0 && (pageWidth != w || pageHeight != h || scale != density))
            w / pageWidth to h / pageHeight else null
        pageWidth = w
        pageHeight = h
        scale = density
        return change
    }

    companion object {
        const val MAX_SAMPLES = 1024

        // Require a broad contact on both axes. Devices reporting zero touch size,
        // or a narrow tilted fingertip, continue using their normal touch stream.
        fun palm(major: Float, minor: Float, density: Float): Boolean =
            density > 0f && major >= 112f * density && minor >= 76f * density

        /** Thin an exceptionally long uninterrupted trace, keeping both endpoints
         * and their timestamps. No completed glyphs are evicted from the page.
         */
        fun compact(points: MutableList<FloatArray>, times: MutableList<Long>): Boolean {
            if (points.size < MAX_SAMPLES) return false
            var write = 1
            for (i in 2 until points.lastIndex step 2) {
                points[write] = points[i]
                times[write++] = times[i]
            }
            points[write] = points.last()
            times[write++] = times.last()
            points.subList(write, points.size).clear()
            times.subList(write, times.size).clear()
            return true
        }
    }
}
