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
    @JvmStatic fun bestCluster(result: NeuralModel.Fused): String? =
        keyboardWords(result).firstOrNull()?.takeIf {
            it.codePointCount(0, it.length) == 1 && InkCodePoints.isHan(it.codePointAt(0))
        }

    fun <T> supplement(base: List<T>, extra: List<T>, label: (T) -> String): List<T> {
        if (extra.isEmpty()) return base
        val known = base.mapTo(hashSetOf(), label)
        val additions = extra.filter { known.add(label(it)) }.take(3)
        return base.take(4) + additions + base.drop(4)
    }

    /** Shared final stage. Only matching shape AND stroke evidence can challenge a weak leader. */
    fun finish(base: List<Fused>, result: NeuralModel.Fused, images: List<Image>): List<Fused> {
        val directed = if (base.isEmpty() && result.directional != null && result.directional.margin >= .05f)
            result.directional.words.map { Fused(it, 0f, 0f, 0f, 0f) }
        else withDirections(base, result.directional, images)
        val ranked = includeRetry(confirmedOrder(withCommon(directed, result.common), result.corroboratedGlyph), result)
        if (result.image?.suspectTrace == true) return ranked
        val extra = result.extensions.ifEmpty { result.additional }
        if ((extra.isEmpty() && result.independent.isEmpty()) || ranked.any { it.text.codePointCount(0, it.text.length) > 1 }) return ranked
        val winner = ranked.firstOrNull()
        val protectLeader = result.corroboratedGlyph != null || winner != null && (
            winner.text in result.additional ||
                winner.text == result.directional?.words?.firstOrNull() ||
                winner.text == result.track.firstOrNull()?.text && winner.text == images.firstOrNull()?.text ||
                images.any { it.text == winner.text && it.probability >= .65f })
        val out = linkedMapOf<String, Fused>()
        fun add(item: Fused) { out.putIfAbsent(item.text, item) }
        fun offer(text: String) {
            if (text !in out) add(ranked.firstOrNull { it.text == text } ?: Fused(text, 0f, 0f, 0f, 0f))
        }
        val directions = result.directional?.takeIf { winner != null || it.margin >= .05f }?.words.orEmpty()
        val independent = result.independent.firstOrNull()
        val strongImage = images.any { it.text == winner?.text && it.probability >= .85f }
        if (independent != null && !strongImage &&
            (independent == result.corroboratedGlyph || independent == directions.firstOrNull())) {
            offer(independent)
        }
        if (protectLeader && winner != null) add(winner)
        result.shapeMatch?.takeIf { winner == null || it in result.independent }?.let(::offer)
        winner?.let(::add)
        // Interleave the already computed hypotheses without another inference.
        independent?.let(::offer)
        directions.firstOrNull()?.let(::offer)
        if (winner != null && winner.text in extra.take(3)) {
            extra.take(2).firstOrNull { it.codePointAt(0) > 0xffff }?.let(::offer)
        }
        result.independent.drop(1).forEach(::offer)
        directions.getOrNull(1)?.let(::offer)
        ranked.take(3).forEach(::add)
        result.additional.firstOrNull()?.let(::offer)
        extra.take(2).forEach(::offer)
        ranked.take(8).forEach(::add)
        extra.forEach(::offer)
        ranked.forEach(::add)
        return out.values.take(SCROLLABLE_LIMIT)
    }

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
    // A long winding stroke among a few shorter ones suggests joined strokes.
    // Use distance relative to the stroke's own bounds, independent of sample rate.
    fun connected(strokes: List<Array<FloatArray>>): Boolean = strokes.size in 1..8 && strokes.any { line ->
        if (line.size < 4) return@any false
        var left = line[0][0]
        var right = left
        var top = line[0][1]
        var bottom = top
        var length = 0f
        for (i in 1 until line.size) {
            val x = line[i][0]
            val y = line[i][1]
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
            length += kotlin.math.hypot(x - line[i - 1][0], y - line[i - 1][1])
        }
        val extent = maxOf(right - left, bottom - top)
        extent > 0f && length >= 2.5f * extent
    }

    // Preserve the decoder's structural vote (人/入, 干/千) only for close matches.
    // A long connected stroke can disagree with stroke-order templates. Require
    // strong raster support and an existing runner-up before changing the leader.
    fun refine(
        fused: List<Fused>, candidates: List<HandwritingDecision.Candidate>,
        connected: Boolean, suspect: Boolean,
    ): List<Fused> {
        if (suspect || fused.size < 2) return fused
        val first = fused[0]
        val second = fused[1]
        val gap = first.share - second.share
        val structural = candidates.any { it.text == second.text && it.source.endsWith("+stroke") } &&
            when (second.text) {
                "人" -> first.text == "入"
                "入" -> first.text == "人"
                "干" -> first.text == "千"
                "千" -> first.text == "干"
                "日", "曰" -> first.text in setOf("日", "曰")
                "未", "末" -> first.text in setOf("未", "末")
                "土", "士" -> first.text in setOf("土", "士")
                else -> false
            }
        val raster = connected && candidates.any {
            it.text == second.text && (it.ctcProbability ?: 0.0) in 0.90..1.0
        } && first.image < .1f && second.track > 0f
        if (!(structural && gap in 0f..0.12f || raster && gap in 0f..0.06f)) return fused
        // Swap the order only. Keep measured shares intact for uncertainty reporting.
        return listOf(second, first) + fused.drop(2)
    }

    // Use the existing shape classifier as a vote, never as an independent
    // source of automatic input. Keep the original shares and all tap choices.
    fun corroborate(
        ranked: List<Fused>, tracks: List<Track>, images: List<Image>,
        shapes: List<String>, suspect: Boolean,
    ): List<Fused> {
        if (suspect || ranked.size < 2 || tracks.size < 2 || shapes.isEmpty()) return ranked
        val stroke = tracks.first()
        val lead = stroke.score - tracks[1].score
        if (lead !in 0f..(4 * TEMPERATURE) || ranked.first().share < ranked[1].share) return ranked
        val raster = images.maxByOrNull { it.probability } ?: return ranked
        val leader = ranked.first().text
        if (leader != stroke.text && leader != raster.text || images.any { it.probability !in 0f..1f }) return ranked
        if (leader == stroke.text && shapes.first() == leader && lead >= .5f) return ranked
        val vote = when {
            // A confident OCR result alone can still confuse similar radicals.
            raster.probability >= .55f && raster.text in shapes -> raster.text
            // A unique template can resolve a close OCR pair if the stroke
            // classifier has no clear winner either.
            lead <= TEMPERATURE && raster.probability < .80f && shapes.size == 1 &&
                images.any { it.text == shapes.first() && it.probability >= .20f } -> shapes.first()
            else -> leader
        }
        if (leader == raster.text && vote != leader && raster.probability >= .60f &&
            raster.probability - (images.firstOrNull { it.text == vote }?.probability ?: 0f) > .35f
        ) return ranked

        val choice = calibratedChoice(ranked, tracks, images, shapes, vote, raster, lead)
        if (choice.length != 1 || choice[0].code !in 0x4e00..0x9fff) return ranked
        val index = ranked.indexOfFirst { it.text == choice }
        if (index !in 1..3) return ranked
        return ranked.toMutableList().apply { add(0, removeAt(index)) }
    }

    // Conditional logit from tools/handwriting/train_consensus.py. Only the
    // synthetic calibration set is used for the coefficients shipped here.
    private fun calibratedChoice(
        ranked: List<Fused>, tracks: List<Track>, images: List<Image>, shapes: List<String>,
        vote: String, raster: Image, lead: Float,
    ): String {
        val stroke = tracks.first()
        fun score(text: String): Float {
            val p = images.firstOrNull { it.text == text }?.probability
            var value = if (text == stroke.text) -.214f + 1.255f * stroke.score + 3.101f * lead else 0f
            if (tracks.any { it.text == text }) value += .194f
            if (p != null) value += 2.799f * p + 3.238f
            if (text in shapes) value += 1.267f
            if (text == shapes.first()) value += 1.157f
            if (text == shapes.singleOrNull()) value += .462f
            return value
        }
        var best = vote
        var high = score(vote)
        val threshold = high + 1.5f
        for (index in 0 until minOf(4, ranked.size)) {
            val text = ranked[index].text
            val value = score(text)
            if (value > high) {
                high = value
                best = text
            }
        }
        if (high <= threshold) return vote
        val support = images.firstOrNull { it.text == best }?.probability ?: return vote
        if (support < .25f || best != raster.text && (raster.probability >= .6f || shapes.size != 1)) return vote
        val weakStroke = stroke.score < .30f && stroke.text !in shapes &&
            best == raster.text && support >= .40f
        return if (weakStroke || best in shapes || tracks.any { it.text == best }) best else vote
    }

    fun withDirections(
        base: List<Fused>, match: InkDirections.Match?, images: List<Image>,
    ): List<Fused> {
        if (match == null || base.isEmpty() || base.first().text.singleOrNull()?.code?.let { it in 0x3400..0x9fff } != true) return base
        val strong = images.any { it.text == base.first().text && it.probability >= .85f }
        val ordered = linkedMapOf<String, Fused>()
        fun add(text: String) {
            ordered.putIfAbsent(text, base.firstOrNull { it.text == text } ?: Fused(text, 0f, 0f, 0f, 0f))
        }
        if (strong || match.margin < .05f) add(base.first().text)
        add(match.words.first())
        base.take(3).forEach { add(it.text) }
        match.words.forEach(::add)
        base.forEach { ordered.putIfAbsent(it.text, it) }
        // A unique shape outside the direction alphabet cannot be proposed
        // by that model. Keep its existing first-page slot without moving the leader.
        val outside = match.outside ?: return ordered.values.toList()
        val source = base.indexOfFirst { it.text == outside }
        if (source != 4 || base[source].fused != 0f) return ordered.values.toList()
        val result = ordered.values.toMutableList()
        val index = result.indexOfFirst { it.text == outside }
        if (index > 4) result.add(4, result.removeAt(index))
        return result
    }

    fun withCommon(base: List<Fused>, common: CommonGlyphs?): List<Fused> {
        if (common == null || base.isEmpty()) return base
        val words = base.map { it.text }
        val ordered = common.merge(words)
        if (ordered == words) return base
        val byText = base.associateBy { it.text }
        return ordered.map { word -> byText[word] ?: Fused(word, 0f, 0f, 0f, 0f) }
    }

    /** Keep existing scores, manual-only alternatives, phrases and rejected traces intact. */
    fun confirmedOrder(words: List<Fused>, glyph: String?): List<Fused> {
        if (glyph.isNullOrEmpty() || words.size < 2 || words.first().text.length != 1) return words
        val pos = words.indexOfFirst { it.text == glyph }
        if (pos <= 0) return words
        return words.toMutableList().apply { add(0, removeAt(pos)) }
    }

    fun includeRetry(base: List<Fused>, result: NeuralModel.Fused): List<Fused> {
        // image() intentionally scores individual glyphs only. Bring confirmed
        // full lines back here for both the keyboard and the handwriting pad.
        // Never use uncertainCandidates or let a different cut replace a leader.
        val recognized = result.image?.candidates.orEmpty()
        val sequence = recognized.filter { it.text.codePointCount(0, it.text.length) > 1 }
        if (result.lineWords.isNotEmpty() || sequence.isNotEmpty()) {
            val words = linkedSetOf<String>()
            result.lineWords.firstOrNull()?.let { words.add(it) }
            sequence.take(2).forEach { words.add(it.text) }
            words.addAll(result.lineWords)
            val lines = words.filterNot { word -> base.any { it.text == word } }
                .map { Fused(it, 0f, 0f, 0f, 0f) }
            val leader = base.firstOrNull()?.text
            val preserve = leader != null && (leader.codePointCount(0, leader.length) > 1 ||
                result.lineWords.isEmpty())
            return if (preserve) base.take(1) + lines + base.drop(1) else lines + base
        }
        if (result.manualPairs.isNotEmpty() && base.isNotEmpty()) {
            val extras = result.manualPairs.map { Fused(it, 0f, 0f, 0f, 0f) }
            return supplement(base, extras) { it.text }
        }
        val text = result.repairedGlyph ?: return base
        if (base.any { it.text == text }) return base
        return base.toMutableList().apply { add(minOf(1, size), Fused(text,0f,0f,0f,0f)) }
    }

    // Final scrolling slot only. Never displace a tap target or create a
    // candidate for an otherwise empty, rejected or already multi-glyph result.
    fun withNarrowPair(base: List<String>, pair: String?): List<String> {
        if (pair == null || base.isEmpty() || base.size >= SCROLLABLE_LIMIT ||
            pair.codePointCount(0, pair.length) != 2 || base.any { it.codePointCount(0, it.length) != 1 }
        ) return base
        return base + pair
    }

    fun keyboardWords(result: NeuralModel.Fused, connected: Boolean = false, rank: (List<Fused>) -> List<Fused> = { it }): List<String> =
        withNarrowPair(keyboardBaseWords(result, connected, rank), result.narrowPair)

    fun keyboardBaseWords(result: NeuralModel.Fused, connected: Boolean, rank: (List<Fused>) -> List<Fused> = { it }): List<String> {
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
        val ranked = refine(rank(fused), raster?.candidates.orEmpty(), connected, raster?.suspectTrace == true)
        val confirmed = corroborate(ranked, tracks, images, result.additional, raster?.suspectTrace == true)
        val recovered = finish(confirmed, result, images)
        return scrollableWords(recovered, raster?.uncertainCandidates.orEmpty(), raster?.suspectTrace == true)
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
                if (InkCodePoints.isHan(cp)) words.add(text)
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
