// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure stroke preprocessing used by H4: outlier filtering, equal-distance resampling and
 * midpoint smoothing.
 *
 * Coordinates stay in whatever unit the caller uses (dp here). That is deliberate: the
 * recognition pipeline ([org.fcitx.fcitx5.android.input.handwriting.offline.InkGeometry])
 * performs its own scale-independent normalisation and rejects ink whose longest side is below
 * 3 units, so a pre-normalised trajectory (extent 2 in [-1, 1]) makes every glyph unreadable.
 * Cleaning therefore must never rescale.
 *
 * [normalize] is kept for scale-free comparisons (diagnostics, offline evaluation) and must not
 * be inserted in front of the recognition path.
 */
internal object HandwritingPreprocess {
    const val MIN_POINT_DISTANCE = 0.35f
    const val RESAMPLE_STEP = 2f
    const val MAX_POINTS_PER_STROKE = 256
    const val NORMALIZED_EXTENT = 2f

    /** Keep a completed down/up dot alongside strokes, but reject lone samples and tap-only ink. */
    fun filterOutliers(strokes: List<List<FloatArray>>): List<List<FloatArray>> = strokes.mapNotNull { stroke ->
        val filtered = ArrayList<FloatArray>(stroke.size)
        var samples = 0
        for (point in stroke) {
            if (point.size < 2) continue
            if (!point[0].isFinite() || !point[1].isFinite()) continue
            samples++
            if (filtered.isEmpty() ||
                hypot(point[0] - filtered.last()[0], point[1] - filtered.last()[1]) >= MIN_POINT_DISTANCE
            ) {
                filtered += floatArrayOf(point[0], point[1])
            }
        }
        filtered.takeIf { samples >= 2 }
    }.takeIf { lines -> lines.any { it.size >= 2 } }.orEmpty()

    /** Equal-distance resampling; a long stroke is compressed to [maxPoints] points. */
    fun resample(
        strokes: List<List<FloatArray>>,
        step: Float = RESAMPLE_STEP,
        maxPoints: Int = MAX_POINTS_PER_STROKE,
    ): List<List<FloatArray>> = strokes.mapNotNull { stroke ->
        if (stroke.isEmpty()) return@mapNotNull null
        if (stroke.size == 1) return@mapNotNull stroke
        var total = 0f
        for (index in 1 until stroke.size) {
            total += hypot(stroke[index][0] - stroke[index - 1][0], stroke[index][1] - stroke[index - 1][1])
        }
        if (!total.isFinite() || total <= 0f) return@mapNotNull null
        val cap = maxPoints.coerceAtLeast(2)
        val effectiveStep = max(step.coerceAtLeast(0.01f), total / (cap - 1))
        val out = ArrayList<FloatArray>(min(cap, (total / effectiveStep).toInt() + 2))
        out += floatArrayOf(stroke.first()[0], stroke.first()[1])
        var travelled = 0f
        var nextAt = effectiveStep
        for (index in 1 until stroke.size) {
            val from = stroke[index - 1]
            val to = stroke[index]
            val segment = hypot(to[0] - from[0], to[1] - from[1])
            // Reserve one slot for the measured endpoint even when float rounding
            // puts the final interpolated sample just before the pen lifts.
            while (out.size < cap - 1 && segment > 0f && travelled + segment >= nextAt) {
                val fraction = (nextAt - travelled) / segment
                out += floatArrayOf(
                    from[0] + (to[0] - from[0]) * fraction,
                    from[1] + (to[1] - from[1]) * fraction,
                )
                nextAt += effectiveStep
            }
            travelled += segment
        }
        val last = floatArrayOf(stroke.last()[0], stroke.last()[1])
        if (out.last()[0] != last[0] || out.last()[1] != last[1]) out += last
        out
    }

    /** One 1:2:1 smoothing pass, retaining sharp reversals and endpoints. */
    fun smooth(strokes: List<List<FloatArray>>): List<List<FloatArray>> = strokes.map { stroke ->
        if (stroke.size < 3) return@map stroke
        ArrayList<FloatArray>(stroke.size).apply {
            add(floatArrayOf(stroke.first()[0], stroke.first()[1]))
            for (index in 1 until stroke.lastIndex) {
                val previous = stroke[index - 1]
                val current = stroke[index]
                val next = stroke[index + 1]
                // Keep hooked turns in joined strokes. Midpoint smoothing can
                // erase the tip when both neighbours lie on the same side.
                val ax = current[0] - previous[0]
                val ay = current[1] - previous[1]
                val bx = next[0] - current[0]
                val by = next[1] - current[1]
                if (index == stroke.lastIndex - 1 && ax * bx + ay * by < -.5f * hypot(ax, ay) * hypot(bx, by)) {
                    add(floatArrayOf(current[0], current[1]))
                    continue
                }
                add(
                    floatArrayOf(
                        (previous[0] + current[0] * 2f + next[0]) / 4f,
                        (previous[1] + current[1] * 2f + next[1]) / 4f,
                    )
                )
            }
            add(floatArrayOf(stroke.last()[0], stroke.last()[1]))
        }
    }

    /**
     * Fits the longest side into [-1, 1] while preserving aspect ratio.
     *
     * Scale-free helper only: the recognition path normalises inside the offline model and
     * expects pad coordinates, so [preprocess] intentionally does not call this.
     */
    fun normalize(strokes: List<List<FloatArray>>, extent: Float = NORMALIZED_EXTENT): List<List<FloatArray>> {
        val points = strokes.flatten()
        if (points.isEmpty()) return emptyList()
        val minX = points.minOf { it[0] }
        val maxX = points.maxOf { it[0] }
        val minY = points.minOf { it[1] }
        val maxY = points.maxOf { it[1] }
        val width = maxX - minX
        val height = maxY - minY
        val longest = max(width, height)
        if (!longest.isFinite() || longest < 0.001f) return emptyList()
        val scale = extent / longest
        val cx = (minX + maxX) / 2f
        val cy = (minY + maxY) / 2f
        return strokes.map { stroke ->
            stroke.map { point -> floatArrayOf((point[0] - cx) * scale, (point[1] - cy) * scale) }
        }
    }

    /** H4 cleanup for recognition: outliers, resampling, smoothing — never a rescale. */
    fun preprocess(strokes: List<List<FloatArray>>): List<List<FloatArray>> =
        smooth(resample(filterOutliers(strokes)))
}
