// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.GZIPInputStream
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingFusion
import org.fcitx.fcitx5.android.input.handwriting.offline.InkEvidence
import org.fcitx.fcitx5.android.input.handwriting.offline.InkGeometry
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Explicit lab replay only. The external Tegaki corpus is never packaged with the app. */
class HandwritingCorpusTest {
    @Test fun replayReferenceInk() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("replayInk") == "true")
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val file = File(context.cacheDir, "corpus-v045.json.gz")
        val samples = GZIPInputStream(file.inputStream()).bufferedReader().use {
            JSONObject(it.readText()).getJSONArray("samples")
        }
        val group = args.getString("inkGroup") ?: "development"
        val expected = mapOf("development" to 78, "heldout" to 512, "synthetic-connected" to 64, "noise-heldout" to 300).getValue(group)
        val clean = args.getString("preprocessInk") != "false"
        var count = 0
        var rasterAvailable = 0
        fun report(message: String) = runner.sendStatus(0, Bundle().apply { putString("stream", message + "\n") })
        NeuralModel(context).use { model ->
            model.warmUp()
            for (n in 0 until samples.length()) {
                val sample = samples.getJSONObject(n)
                if (sample.getString("group") != group) continue
                val source = sample.getJSONArray("strokes")
                val raw = List(source.length()) { j ->
                    val stroke = source.getJSONArray(j)
                    List(stroke.length()) { i ->
                        val point = stroke.getJSONArray(i)
                        floatArrayOf(point.getDouble(0).toFloat(), point.getDouble(1).toFloat())
                    }
                }
                val ink = (if (clean) HandwritingPreprocess.preprocess(raw) else raw).map { it.toTypedArray() }
                val result = try {
                    model.recognizeFused(ink, true, null)
                } catch (error: IllegalArgumentException) {
                    report(listOf("INK", group, clean, sample.getString("name"), 0, 0, 0,
                        "Rejected: " + error.message, 0).joinToString("\t"))
                    count++
                    continue
                }
                val raster = result.image
                if (raster != null) rasterAvailable++
                val track = HandwritingFusion.track(result.track)
                if (group == "noise-heldout") assertTrue("Scribble leaked into stroke candidates", track.isEmpty())
                val image = HandwritingFusion.image(raster?.candidates.orEmpty())
                val fused = HandwritingFusion.fuse(track, image, limit = HandwritingFusion.SCROLLABLE_LIMIT)
                val words = HandwritingFusion.keyboardWords(result)
                val baseline = HandwritingFusion.scrollableWords(fused, raster?.uncertainCandidates.orEmpty(), raster?.suspectTrace == true)
                if (!result.rasterOnlyLeader) assertEquals(baseline, words)
                assertEquals(words.distinct(), words)
                assertTrue(words.size <= HandwritingFusion.SCROLLABLE_LIMIT)
                val target = sample.getString("name")
                fun rank(list: List<String>) = list.indexOf(target) + 1
                val trace = if (ink.size == 1) InkEvidence.inspect(InkGeometry.normalize(ink)) else null
                report(listOf("INK", group, clean, target, rank(track.map { it.text }),
                    rank(image.map { it.text }), rank(words), words.take(5).joinToString(""), result.totalMillis, rank(baseline),
                    trace?.pathRatio, trace?.axisFraction, trace?.crossings, trace?.suspect,
                    image.firstOrNull()?.probability).joinToString("\t"))
                count++
            }
        }
        assertEquals(expected, count)
        assertTrue("Raster model unavailable", rasterAvailable > 0)
    }
}
