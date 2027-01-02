// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.res.AssetManager
import android.graphics.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.fcitx.fcitx5.android.input.translation.PhotoText
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/** The photo and ink paths share the bundled Paddle recognizer and alphabet,
 * but a photo must not keep an ink worker or an inference session resident. */
internal class PhotoRecognizer(private val assets: AssetManager) {
    private val env = OrtEnvironment.getEnvironment()

    private fun open(path: String) = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        options.addConfigEntry("session.inter_op.allow_spinning", "0")
        InkConsensus.openAsset(assets, path, env, options)
    }

    private fun input(bitmap: Bitmap, detect: Boolean): OnnxTensor {
        val w = bitmap.width
        val h = bitmap.height
        val plane = w * h
        val rgb = IntArray(plane)
        bitmap.getPixels(rgb, 0, w, 0, 0, w, h)
        val data = FloatArray(plane * 3)
        val mean = if (detect) floatArrayOf(.485f, .456f, .406f) else floatArrayOf(.5f,.5f,.5f)
        val std = if (detect) floatArrayOf(.229f, .224f, .225f) else mean
        for (c in 0..2) {
            val shift = 8 * c // BGR
            val offset = c * plane
            for (i in rgb.indices) {
                data[offset+i] = (((rgb[i] ushr shift) and 255)/255f - mean[c]) / std[c]
            }
        }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1,3,h.toLong(),w.toLong()))
    }

    private fun detect(model: OrtSession, image: Bitmap, maxSide: Int): List<PhotoText.Line> {
        val factor = maxSide.toFloat() / maxOf(image.width, image.height)
        fun side(n: Int) = (n * factor / 32).roundToInt().coerceIn(1,maxSide/32) * 32
        val w = side(image.width)
        val h = side(image.height)
        val sx = image.width.toFloat() / w
        val sy = image.height.toFloat() / h
        val scaled = Bitmap.createScaledBitmap(image, w, h, true)
        try {
            input(scaled, true).use { tensor ->
                model.run(mapOf("x" to tensor)).use { result ->
                    val buffer = (result[0] as OnnxTensor).floatBuffer
                    val scores = FloatArray(w*h)
                    require(buffer.remaining() == scores.size)
                    buffer.get(scores)
                    return PhotoText.regions(scores, w, h).map {
                        it.copy(cx = it.cx * sx, cy = it.cy * sy, width = it.width * sx, height = it.height * sy)
                    }
                }
            }
        } finally {
            if (scaled !== image) scaled.recycle()
        }
    }

    suspend fun read(image: Bitmap): List<PhotoText.Read> {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val lines = open("translation/pp-ocrv5-det.onnx").use { model ->
            val first = detect(model, image, 960)
            PhotoText.forLargePrint(first, minOf(image.width, image.height)) {
                ctx.ensureActive()
                detect(model, image, 448)
            }
        }
        ctx.ensureActive()
        if (lines.isEmpty()) return emptyList()
        val labels = listOf("") + assets.open("handwriting/characters.txt").bufferedReader().use { it.readLines() } + " "
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        return open("handwriting/rec.onnx").use { model ->
            lines.map { line ->
                ctx.ensureActive()
                val width = (48 * line.width / line.height).roundToInt().coerceIn(16,1536)
                val strip = Bitmap.createBitmap(width, 48, Bitmap.Config.ARGB_8888)
                val text = try {
                    Canvas(strip).apply {
                        drawColor(Color.WHITE)
                        translate(width * .5f, 24f)
                        scale(width / line.width, 48f / line.height)
                        rotate(-line.degrees)
                        translate(-line.cx, -line.cy)
                        drawBitmap(image, 0f, 0f, paint)
                    }
                    input(strip, false).use { tensor ->
                        model.run(mapOf("x" to tensor)).use { result ->
                            PhotoText.decode((result[0] as OnnxTensor).floatBuffer, labels)
                        }
                    }
                } finally {
                    strip.recycle()
                }
                // Even an unread price or a weak word occupies space in the photograph.
                // Reserve its box without sending it to translation or guessing its value.
                PhotoText.Read(line, text.orEmpty())
            }
        }
    }
}

