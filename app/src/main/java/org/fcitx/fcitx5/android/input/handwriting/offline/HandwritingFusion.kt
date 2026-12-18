// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import kotlin.math.exp

/**
 * Pure two-path ranking for handwriting candidates.
 *
 * Zinnia margins and CTC glyph probabilities live on different scales, so each path is
 * normalised inside itself before the weighted sum. A path that is absent contributes zero
 * to every candidate (the other path still ranks the list) and never breaks the UI.
 */
internal object HandwritingFusion {
    const val TRACK_WEIGHT = 0.55f
    const val IMAGE_WEIGHT = 0.45f
    const val TEMPERATURE = 0.25f
    const val LIMIT = 10
    const val SCROLLABLE_LIMIT = 16
    const val ESCALATE_SHARE = 0.80f
    const val ESCALATE_SHAPE_SHARE = 0.70f

    data class Track(val text: String, val score: Float)
    data class Image(val text: String, val probability: Float)

    /** [share] is the fused value renormalised over the retained candidates (top-1 confidence). */
    data class Fused(val text: String, val track: Float, val image: Float, val fused: Float, val share: Float)

    /** SVM margins are uncalibrated; softmax over the retained margin order is only for ranking. */
    fun softmax(scores: List<Float>, temperature: Float = TEMPERATURE): List<Float> {
        if (scores.isEmpty()) return emptyList()
        val t = temperature.coerceAtLeast(0.01f)
        val max = scores.maxOrNull() ?: 0f
        val exps = scores.map { exp(((it - max) / t).toDouble()).toFloat() }
        val sum = exps.sum()
        return if (sum.isFinite() && sum > 0f) exps.map { it / sum } else scores.map { 1f / scores.size }
    }

    fun fuse(
        track: List<Track>,
        image: List<Image>,
        trackWeight: Float = TRACK_WEIGHT,
        imageWeight: Float = IMAGE_WEIGHT,
        limit: Int = LIMIT,
    ): List<Fused> {
        if (track.isEmpty() && image.isEmpty()) return emptyList()
        val trackOrdered = track.filter { it.text.isNotEmpty() && it.score.isFinite() }
            .sortedByDescending { it.score }
            .distinctBy { it.text }
        val imageOrdered = image.filter { it.text.isNotEmpty() && it.probability.isFinite() && it.probability > 0f }
            .sortedByDescending { it.probability }
            .distinctBy { it.text }

        val trackProbabilities = softmax(trackOrdered.map { it.score })
        val imageTotal = imageOrdered.sumOf { it.probability.toDouble() }.toFloat()
        val imageProbabilities = if (imageTotal > 0f) imageOrdered.map { it.probability / imageTotal } else emptyList()

        class Scores {
            var track = 0f
            var image = 0f
        }

        val candidates = LinkedHashMap<String, Scores>()
        trackOrdered.forEachIndexed { index, item ->
            candidates.getOrPut(item.text) { Scores() }.track = trackProbabilities[index]
        }
        imageOrdered.forEachIndexed { index, item ->
            candidates.getOrPut(item.text) { Scores() }.image = imageProbabilities[index]
        }

        val weights = (trackWeight.coerceIn(0f, 1f) + imageWeight.coerceIn(0f, 1f)).takeIf { it > 0f } ?: 1f
        val weightedTrack = trackWeight.coerceIn(0f, 1f) / weights
        val weightedImage = imageWeight.coerceIn(0f, 1f) / weights

        val raw = candidates.map { (text, scores) ->
            Fused(text, scores.track, scores.image, weightedTrack * scores.track + weightedImage * scores.image, 0f)
        }
        val total = raw.sumOf { it.fused.toDouble() }.toFloat()
        return raw
            .map { it.copy(share = if (total > 0f) it.fused / total else 0f) }
            .sortedWith(
                compareByDescending<Fused> { it.fused }
                    .thenByDescending { it.track }
                    .thenByDescending { it.image }
                    .thenBy { it.text }
            )
            .take(limit.coerceAtLeast(1))
    }

    // With a four-temperature lead, the runner-up has <2% of the leader's
    // softmax weight. Don't override such a clear stroke match on raster evidence alone.
    internal fun canPromoteRaster(track: List<Track>, images: List<Image>): Boolean {
        val glyph = images.singleOrNull() ?: return false
        if (glyph.probability !in 0.90f..1f || glyph.text.singleOrNull()?.let { it.code in 0x3400..0x9fff } != true) return false
        if (track.size < 2) return false
        // Zinnia returns descending margins, and singleHan preserves that order.
        return track[0].score - track[1].score in 0f..(4 * TEMPERATURE)
    }

    // Once the strip is in use, append new raster hypotheses without moving touch targets.
    internal fun keyboardUpdate(previous: List<String>, incoming: List<String>, engaged: Boolean): List<String> =
        if (engaged) (previous + incoming).distinct().take(SCROLLABLE_LIMIT)
        else incoming.take(SCROLLABLE_LIMIT)

    // The stroke model must guess a substitute when its alphabet lacks the glyph.
    // Trust a strong lone raster reading only for explicit keyboard choices.
    fun keyboardWords(result: NeuralModel.Fused): List<String> {
        val raster = result.image
        val images = image(raster?.candidates.orEmpty())
        val tracks = track(result.track)
        val preferRaster = result.rasterOnlyLeader && raster?.suspectTrace == false &&
            canPromoteRaster(tracks, images)
        val fused = fuse(
            tracks, images,
            trackWeight = if (preferRaster) IMAGE_WEIGHT else TRACK_WEIGHT,
            imageWeight = if (preferRaster) TRACK_WEIGHT else IMAGE_WEIGHT,
            limit = SCROLLABLE_LIMIT,
        )
        return scrollableWords(fused, raster?.uncertainCandidates.orEmpty(), raster?.suspectTrace == true)
    }

    // A glyph missing from the stroke alphabet can only come from raster recognition.
    // Keep low-confidence alternatives out of scoring and auto-selection. Only expose
    // them after an existing list of explicit tap targets on the scrolling keyboard.
    fun scrollableWords(
        fused: List<Fused>, manual: List<HandwritingDecision.Candidate>, suspectTrace: Boolean,
    ): List<String> {
        // Keep the first page untouched. Reserve two scrolling slots for raster-only
        // glyphs when the stroke recognizer has filled the entire list.
        val reserve = if (!suspectTrace && manual.isNotEmpty()) 2 else 0
        val words = fused.take(SCROLLABLE_LIMIT - reserve).mapTo(linkedSetOf()) { it.text }
        if (!suspectTrace && words.isNotEmpty() && words.size < SCROLLABLE_LIMIT) {
            for (candidate in manual) {
                val text = candidate.text
                val p = candidate.ctcProbability ?: continue
                if (!p.isFinite() || p < 0.01 || text.codePointCount(0, text.length) != 1) continue
                val cp = text.codePointAt(0)
                if (cp in 0x3400..0x4dbf || cp in 0x4e00..0x9fff ||
                    cp in 0x20000..0x2a6df || cp in 0x2a700..0x2ee5f ||
                    cp in 0x30000..0x323af
                ) words.add(text)
                if (words.size == SCROLLABLE_LIMIT) break
            }
        }
        if (reserve > 0) for (candidate in fused.drop(SCROLLABLE_LIMIT - reserve)) {
            if (words.size == SCROLLABLE_LIMIT) break
            words.add(candidate.text)
        }
        return words.toList()
    }

    /** H4 gate: only low-confidence (or shape-confusable) top-1 needs the heavier evaluation. */
    fun shouldEscalate(fused: List<Fused>, shapeLike: Boolean): Boolean {
        val top = fused.firstOrNull() ?: return true
        return top.share < if (shapeLike) ESCALATE_SHAPE_SHARE else ESCALATE_SHARE
    }

    fun track(matches: List<ZinniaModel.Match>): List<Track> = matches.map { Track(it.text, it.score) }

    fun image(candidates: List<HandwritingDecision.Candidate>): List<Image> = candidates.mapNotNull { candidate ->
        val probability = candidate.ctcProbability ?: return@mapNotNull null
        if (candidate.text.isEmpty() || candidate.text.codePointCount(0, candidate.text.length) != 1) {
            return@mapNotNull null
        }
        Image(candidate.text, probability.toFloat())
    }
}
