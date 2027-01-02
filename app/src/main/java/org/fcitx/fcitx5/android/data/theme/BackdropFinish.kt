// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.view.View
import androidx.annotation.RequiresApi
import kotlin.math.abs

/** Preserve old theme tones on layered planets. Other backgrounds apply tone in their own drawable. */
internal class BackdropFinish private constructor(private val tone: Int) {
    companion object {
        fun forScene(style: KeycapStyle, celestial: Boolean, previous: BackdropFinish? = null): BackdropFinish? =
            when {
                !celestial || style.tone == 0 -> null
                previous?.tone == style.tone -> previous
                else -> BackdropFinish(style.tone)
            }
    }

    private val paint = Paint().apply {
        val mix = abs(tone) * .007f
        val scale = 1f - mix
        val offset = if (tone > 0) 255f * mix else 0f
        colorFilter = ColorMatrixColorFilter(floatArrayOf(
            scale, 0f, 0f, 0f, offset,
            0f, scale, 0f, 0f, offset,
            0f, 0f, scale, 0f, offset,
            0f, 0f, 0f, 1f, 0f
        ))
    }

    @RequiresApi(31)
    fun install(view: View, enabled: Boolean) {
        view.setRenderEffect(if (enabled) RenderEffect.createColorFilterEffect(requireNotNull(paint.colorFilter)) else null)
    }

    fun draw(canvas: Canvas, width: Int, height: Int, render: (Canvas) -> Unit) {
        val saved = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), paint)
        try {
            render(canvas)
        } finally {
            canvas.restoreToCount(saved)
        }
    }
}
