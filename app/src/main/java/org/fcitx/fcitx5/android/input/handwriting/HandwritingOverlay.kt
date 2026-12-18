// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/**
 * G16: one handwriting recognition result in the shape the candidate strip can render.
 *
 * @property text the candidate text as it would be committed to the editor;
 * @property score recognition confidence in `[0, 1]`, used only for ordering/pruning;
 * @property fromStroke whether the text came from the ink itself. Everything produced by
 *   [HandwritingOverlay.chips] today is stroke-derived; the flag exists so a later source
 *   (handwriting prediction or a pinyin gloss merged into the same row) stays distinguishable.
 */
data class OverlayChip(
    val text: String,
    val score: Float,
    val fromStroke: Boolean,
)

/**
 * G16 kernel: turn raw handwriting recognition results into the few chips that may be appended to
 * the candidate strip.
 *
 * Rules, in this order:
 *  1. blank (or whitespace-only) text is dropped;
 *  2. `score < [MIN_SCORE]` is dropped (a `NaN` score can never pass);
 *  3. results are ordered by score descending, then single-character results before longer ones
 *     at the same score, otherwise the caller's order is kept (stable sort);
 *  4. the same text is kept only once — its highest-scoring occurrence, which the ordering above
 *     already puts first;
 *  5. at most [MAX_OVERLAY] chips survive.
 *
 * The function is pure and allocation-light so it can be unit tested on the JVM.
 *
 * ## G16-接线（未完成，本文件只交付内核）
 *
 * The candidate-strip overlay is deliberately not wired in the G16 commit. The pieces it needs and
 * the concrete blockers:
 *
 * 1. **Recognition exit.** `HandwritingWindow` has no single public "recognition result" callback;
 *    both `recognize(manual)` paths end in `renderFast(fused)` / `renderFinal(fused, uncertain)`,
 *    which receive `List<HandwritingFusion.Fused>` (each has `text` and `fused` score). Those two
 *    methods are the unified display exit and the natural place to publish
 *    `HandwritingOverlay.chips(fused.map { it.text to it.fused })`. Existing behaviour must stay:
 *    the results keep filling `HandwritingWindow.candidateRow`, and tapping a chip still calls
 *    `commitCandidate(text)` -> `service.commitText(...)` with the same text.
 *
 * 2. **Strip append point.** `HorizontalCandidateComponent.enhanceWithAux(...)` builds the strip:
 *    engine candidates first, then the typed auxiliary chips through its local
 *    `append(text, type, confidence)` helper. The overlay belongs at the end of that sequence —
 *    after every existing chip (including emoji) and inside whatever `MAX_AUX` cap is introduced —
 *    with `OverlayChip.score` passed as the chip confidence so the existing confidence-driven chip
 *    ranking keeps working. Gate it behind a new `HandwritingOverlayPrefs` reading the AppPrefs
 *    key `handwriting_overlay` (default `false`), exposed in `KeyboardSettingsFragment` through
 *    `AppPrefs.Keyboard.switch(R.string.handwriting_overlay, "handwriting_overlay", false)`.
 *
 * 3. **Blocker A — the bar does not show the strip during handwriting.**
 *    `HandwritingWindow` is an `InputWindow.ExtendedInputWindow`, so
 *    `KawaiiBarComponent.onWindowAttached` pushes `ExtendedWindowAttached`;
 *    `KawaiiBarStateMachine` (its `ExtendedWindowAttached` transition) moves the bar to `Title`, and
 *    `KawaiiBarComponent.switchUiByState` can then only present `TitleUi` — the `CandidateUi` that
 *    hosts the `HorizontalCandidateComponent` recycler is never displayed. The bar area is filled
 *    by the window's own bar extension instead: `HandwritingWindow.onCreateBarExtension()` adds a
 *    mascot plus a `HorizontalScrollView` of `candidateRow`, i.e. the recognizer's text candidates
 *    are already shown there (and tapped through `commitCandidate`). Feeding the strip therefore
 *    has no visible effect until the `Title` state renders the strip (or an equivalent chip row)
 *    as well. That is a structural change to `KawaiiBarComponent` / `KawaiiBarStateMachine` /
 *    `TitleUi`, beyond G16's "do not restructure the handwriting panel" limit, and it would also
 *    have to keep the return-to-keyboard path reachable (`showTitle = false` hides that button
 *    today, so a title-less strip page needs its own way back).
 *
 * 4. **Blocker B — no shared dependency scope.** Every `InputWindow` owns its own
 *    `DependencyManager` (`InputWindow.manager`), while `HorizontalCandidateComponent` lives in
 *    the `InputView` dynamic scope. `HandwritingWindow` cannot `manager.must()` the component, so
 *    a live feed needs a small shared sink (an `object` with a listener/flow, or routing through
 *    the IME service) plus a listener lifecycle that survives window attach/detach.
 *
 * 5. **No user-facing switch yet.** Adding `handwriting_overlay` to the settings while the strip
 *    cannot present the chips would ship a switch that visibly does nothing; it is left for the
 *    commit that lands Blockers A and B.
 */
object HandwritingOverlay {

    /** Maximum number of overlay chips appended to the strip. */
    const val MAX_OVERLAY = 3

    /** Minimum recognition score a result needs to reach the strip. */
    const val MIN_SCORE = 0.55f

    /**
     * @param results recognition results as `text to score`, in the recognizer's preference order.
     * @return up to [MAX_OVERLAY] chips, best first; empty when nothing clears [MIN_SCORE].
     */
    fun chips(results: List<Pair<String, Float>>): List<OverlayChip> {
        if (results.isEmpty() || MAX_OVERLAY <= 0) return emptyList()
        val ranked = results.asSequence()
            .map { (raw, score) -> raw.trim() to score }
            .filter { (text, score) -> text.isNotEmpty() && !score.isNaN() && score >= MIN_SCORE }
            .sortedWith(
                compareByDescending<Pair<String, Float>> { it.second }
                    .thenBy { if (isSingleCharacter(it.first)) 0 else 1 }
            )
        val seen = HashSet<String>(results.size * 2)
        val out = ArrayList<OverlayChip>(MAX_OVERLAY)
        for ((text, score) in ranked) {
            if (!seen.add(text)) continue
            out += OverlayChip(text = text, score = score, fromStroke = true)
            if (out.size >= MAX_OVERLAY) break
        }
        return out
    }

    /** Code-point aware so a surrogate-pair emoji still counts as one character. */
    private fun isSingleCharacter(text: String): Boolean =
        text.codePointCount(0, text.length) == 1
}
