/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import java.text.Normalizer

/**
 * Single source of truth for "may a preedit string be painted right now?".
 *
 * The residue users still report (`lirus`, `baochi`, `xuancheng`, `butong`, `chia`) is a
 * *rendering* problem, not only an engine problem: the engine may echo a stale
 * `InputPanelEvent` long after the candidate was committed, but the keyboard also repaints that
 * echo itself through several independent paths:
 *
 *  - `PreeditComponent.updatePanel` renders `panel.preedit` for every panel event;
 *  - clearing the nine-key preview (`NineKeyLocalCandidates.setPreedit(null)` /
 *    `clear()`) notifies the same listener, which then falls back to the *stale* engine panel;
 *  - `PreeditEmptyStateComponent` flips "has composition" from the engine cache, re-showing the
 *    strip after a commit;
 *  - `InputPanelEvent`/`ClientPreeditEvent` can arrive after `onFinishInput` and paint editor A's
 *    letters over editor B.
 *
 * Instead of adding another guard check at one of those call sites, every transition that ends a
 * composition (commit, new editor, finish input, real selection/edit change) bumps [generation]
 * and clears the previous expectations. A render carries the generation it started from; a
 * render whose generation is no longer current is discarded. On top of that, engine-owned preedit
 * is only allowed while a composition is actually open ([isComposing]) or the host still reports
 * a composing span ([onHostComposingChanged]) — no composing, no preedit.
 *
 * Pure JVM (no Android imports) so it can be unit tested without a device, like
 * [PreeditEchoGate].
 */
internal object PreeditLifecycle {

    /** How long a committed spelling may still be swallowed when the engine echoes it back. */
    const val ECHO_WINDOW_MS = 2_000L

    @Volatile
    private var generation = 0L

    /** The keyboard asked the host for a composition (non-empty `setComposingText`). */
    @Volatile
    private var composing = false

    /** The host reports a live composing span (`getComposingSpanStart/End` or onUpdateSelection). */
    @Volatile
    private var hostComposing = false

    /**
     * Whether this host has ever reported a composing span for the current composition.
     *
     * Some editors (WeChat, QQ) never fill `candidatesStart/End`, so their "no span" answer is
     * *unknown*, not *closed*. Only a host that previously reported a span may veto the keyboard's
     * composition by reporting none — otherwise the strip would stay empty for the whole session
     * on those hosts.
     */
    @Volatile
    private var hostSpanSeen = false

    /** Spellings of the composition that was just committed; their echo must not be painted. */
    @Volatile
    private var expected: Set<String> = emptySet()

    @Volatile
    private var armedAtMs = 0L

    @Volatile
    private var lastPreedit: String = ""

    /**
     * The pinyin left over after a partial candidate commit, re-seated into the host composition
     * by [CommitRemainderPlanner]. Its own echo has to pass the gate even though the *whole*
     * composition is still armed for echo suppression — otherwise the remainder is hidden for a
     * frame and the strip flickers empty right after the user picked a candidate.
     */
    @Volatile
    private var seatedRemainder: String = ""

    /** Incremented by every lifecycle transition; renderers compare against it. */
    val currentGeneration: Long get() = generation

    /** A composition exists in the keyboard or in the host. */
    val isComposing: Boolean get() = composing || hostComposing

    /** Last non-empty preedit this lifecycle accepted; handy for diagnostics and tests. */
    val lastShownPreedit: String get() = lastPreedit

    val isEchoArmed: Boolean get() = expected.isNotEmpty()

    // ---- transitions: every one of them invalidates pending renders -------------------------

    fun onInputStart(now: Long = System.currentTimeMillis()): Long = invalidate(now)

    fun onInputFinish(now: Long = System.currentTimeMillis()): Long = invalidate(now)

    fun onSelectionChanged(now: Long = System.currentTimeMillis()): Long = invalidate(now)

    fun onCompositionClosed(now: Long = System.currentTimeMillis()): Long = invalidate(now)

    private fun invalidate(now: Long): Long {
        generation++
        composing = false
        hostComposing = false
        hostSpanSeen = false
        expected = emptySet()
        armedAtMs = 0L
        lastPreedit = ""
        seatedRemainder = ""
        return generation
    }

    /**
     * A candidate/word went to the editor. The committed spellings replace whatever was expected
     * before, and the composition is finished on both sides, so the next render starts clean.
     */
    fun commit(committed: Collection<String?>, now: Long = System.currentTimeMillis()): Long {
        generation++
        composing = false
        hostComposing = false
        hostSpanSeen = false
        lastPreedit = ""
        seatedRemainder = ""
        val collected = keysOf(committed)
        expected = collected
        armedAtMs = if (collected.isEmpty()) 0L else now
        return generation
    }

    /** The service applied `setComposingText(text)`; empty means the composing span is gone. */
    fun onCompositionApplied(text: CharSequence) {
        val shown = text.toString()
        composing = shown.isNotEmpty()
        hostComposing = composing
        if (!composing) hostSpanSeen = false
        lastPreedit = if (composing) shown else ""
        if (!composing) seatedRemainder = ""
    }

    /**
     * Remember the remainder that was just re-seated into the host composition, so its echo is
     * painted while the committed full composition stays suppressed.
     */
    fun markSeatedRemainder(remainder: String) {
        seatedRemainder = remainder
    }

    /** The pinyin currently re-seated into the host composition after a partial commit, or "". */
    val seatedRemainderText: String get() = seatedRemainder

    /**
     * Host-side truth, read from `BaseInputConnection.getComposingSpanStart/End(ic)` or from
     * `onUpdateSelection(candidatesStart, candidatesEnd)`. A composition the host already closed
     * can never be painted again, however late the engine event is.
     *
     * Only a host that has reported a span before may close the keyboard's composition by
     * reporting none; for hosts that never report spans, "no span" means "unknown".
     */
    fun onHostComposingChanged(spanStart: Int, spanEnd: Int): Boolean {
        val visible = hasVisibleComposition(spanStart, spanEnd)
        hostComposing = visible
        if (visible) {
            hostSpanSeen = true
        } else if (hostSpanSeen) {
            // The host had a span and now reports none: it closed the composition behind our back.
            composing = false
            hostSpanSeen = false
        }
        return visible
    }

    // ---- render gate ------------------------------------------------------------------------

    fun isStale(renderGeneration: Long): Boolean = renderGeneration != generation

    /**
     * Gate for engine-owned preedit (26-key pinyin, engine-fed nine-key syllables).
     *
     * @param engineText the preedit from the panel/client event
     * @param renderGeneration generation captured when the render started
     */
    fun enginePreeditVisible(
        engineText: String,
        renderGeneration: Long = generation,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (isStale(renderGeneration)) return false
        if (engineText.isEmpty()) return false
        if (!isComposing) return false
        // The remainder we just re-seated is ours, not an echo of the committed word.
        if (seatedRemainder.isNotEmpty() && engineText == seatedRemainder) return true
        if (shouldDropEcho(engineText, now)) return false
        return true
    }

    /**
     * True when this preedit must not be treated as "there is a composition".
     * Used by `InputView` to keep a stale echo from flipping the empty-state (and with it the
     * strip/return-key visibility) back to non-empty.
     */
    fun refusesPreedit(preedit: String, now: Long = System.currentTimeMillis()): Boolean {
        if (preedit.isEmpty()) return false
        if (seatedRemainder.isNotEmpty() && preedit == seatedRemainder) return false
        return !isComposing || shouldDropEcho(preedit, now)
    }

    // ---- echo suppression (the UI-side half of CommitPreeditGuard) --------------------------

    fun armEcho(texts: Collection<String?>, now: Long = System.currentTimeMillis()) {
        val collected = keysOf(texts)
        expected = collected
        armedAtMs = if (collected.isEmpty()) 0L else now
    }

    fun shouldDropEcho(preedit: String, now: Long = System.currentTimeMillis()): Boolean {
        if (expected.isEmpty() || preedit.isEmpty()) return false
        if (now - armedAtMs > ECHO_WINDOW_MS) {
            clearEcho()
            return false
        }
        val matched = keys(preedit).any { it in expected }
        if (!matched) clearEcho()
        return matched
    }

    fun clearEcho() {
        expected = emptySet()
        armedAtMs = 0L
    }

    // ---- helpers ----------------------------------------------------------------------------

    fun hasVisibleComposition(spanStart: Int, spanEnd: Int): Boolean =
        spanStart >= 0 && spanEnd > spanStart

    /** Every spelling the engine/host may echo back for the same composition. */
    fun keys(text: String): Set<String> {
        if (text.isEmpty()) return emptySet()
        val result = LinkedHashSet<String>(5)
        result.add(text)
        result.add(LatinPreeditNormalizer.merge(text))
        result.add(LatinPreeditNormalizer.mergeComposition(text))
        result.add(lettersOnly(text))
        result.remove("")
        return result
    }

    private fun keysOf(texts: Collection<String?>): Set<String> {
        val collected = LinkedHashSet<String>(8)
        texts.forEach { text ->
            if (!text.isNullOrEmpty()) collected += keys(text)
        }
        return collected
    }

    private fun lettersOnly(text: String): String {
        // Decompose accented Latin (pinyin tone marks such as `nǐ`) so the base letters survive.
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val out = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            if (ch in 'a'..'z' || ch in 'A'..'Z') out.append(ch.lowercaseChar())
        }
        return out.toString()
    }

    /** Test hook: back to the state of a fresh process. */
    fun resetForTesting() {
        generation = 0L
        composing = false
        hostComposing = false
        hostSpanSeen = false
        expected = emptySet()
        armedAtMs = 0L
        lastPreedit = ""
        seatedRemainder = ""
    }
}
