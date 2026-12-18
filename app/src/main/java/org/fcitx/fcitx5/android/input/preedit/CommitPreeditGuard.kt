/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import java.text.Normalizer

/**
 * Swallows a stale preedit event that can arrive right after a candidate commit.
 *
 * Some hosts/engines deliver the old `InputPanelEvent` after `CommitStringEvent`. If that stale
 * preedit is fed back into `setComposingText`, the editor keeps showing the typed letters (and a
 * later commit can output them a second time).
 *
 * The engine usually writes the preedit with syllable separators (`ji gei wo`) while we commit the
 * merged form (`jigeiwo`), so both spellings are recorded and both are matched on the way back.
 * Only the composition that was just committed is ignored, and only for a short window; any
 * different/empty preedit clears the guard immediately.
 */
internal class CommitPreeditGuard(
    // P0-1: 迟到的回显可能在提交后很久才到，但守卫本身要有时限：每次真实按键都会
    // `FcitxInputMethodService.noteKeyDispatched()` 立刻解除它，窗口只兜住「没有任何按键」的
    // 异常情况，避免守卫长期挂着把同拼写的重打误判成回显（候选条整条不显示）。
    private val windowNanos: Long = 2_000_000_000L
) {
    private var expected: Set<String> = emptySet()
    private var recordedAt: Long = 0L

    fun record(committedComposition: String, now: Long = System.nanoTime()) {
        recordAll(listOf(committedComposition), now)
    }

    /**
     * Nine-key chips commit a decoded word while the keyboard still holds the letters the user
     * typed (`ni bu shi`). The engine echoes that preedit after `CommitStringEvent`, so the letters
     * must be recorded next to the Chinese composition or the editor keeps showing them.
     */
    fun recordAll(texts: Collection<String?>, now: Long = System.nanoTime()) {
        val collected = LinkedHashSet<String>(8)
        texts.forEach { if (!it.isNullOrEmpty()) collected += keys(it) }
        expected = collected
        recordedAt = if (collected.isEmpty()) 0L else now
        // P0-1: a `preedit-trace RECORD` marks what the next stale echo may look like, so the
        // logcat dump shows RECORD -> HIT / CLEAR / nothing for every single commit.
        // 候选栏的 preedit 条独立渲染，同步给 UI 侧的门，避免迟到回显把已提交的拼音重新画出来。
        PreeditEchoGate.recordAll(texts)
        val armedFor = texts.filterNotNull().filter { it.isNotEmpty() }.joinToString("|")
        if (armedFor.isNotEmpty()) PreeditTrace.record(armedFor)
    }

    fun shouldIgnore(preedit: String, now: Long = System.nanoTime()): Boolean {
        if (expected.isEmpty()) return false
        // P0-1: hosts often send an empty composing text while clearing the composition right
        // after `commitText`, and the stale echo can arrive after that. Clearing the guard on the
        // empty event would let the late echo through — exactly the intermittent residue users
        // still see. Keep it armed on empty; the first real keystroke sends a different non-empty
        // preedit and clears it through the mismatch branch below.
        if (preedit.isEmpty()) return false
        val matched = keys(preedit).any { it in expected }
        if (!matched) {
            clear("mismatch")
            return false
        }
        if (now - recordedAt > windowNanos) {
            clear("expired")
            return false
        }
        // P0-1: this event is dropped, so the preview must end up empty. The trace records both
        // the dropped spelling and what the guard was waiting for.
        PreeditTrace.hit(preedit, expected)
        return true
    }

    fun clear() {
        clear("manual")
    }

    private fun clear(reason: String) {
        val wasArmed = expected.isNotEmpty()
        expected = emptySet()
        recordedAt = 0L
        if (wasArmed) PreeditTrace.clear(reason)
    }

    /** Every spelling libime/hosts may echo back for the same composition. */
    private fun keys(text: String): Set<String> {
        if (text.isEmpty()) return emptySet()
        val result = LinkedHashSet<String>(5)
        result.add(text)
        result.add(LatinPreeditNormalizer.merge(text))
        result.add(LatinPreeditNormalizer.mergeComposition(text))
        // 26/9-key residue: the engine may echo `ni bu shi` while we committed `nibushi` (or the
        // other way round), and syllable separators/case differ between hosts. Comparing the
        // letters-only form catches all of those spellings; digits/punctuation are dropped so a
        // Chinese composition never matches an unrelated word.
        result.add(lettersOnly(text))
        result.remove("")
        return result
    }

    private fun lettersOnly(text: String): String {
        // Decompose accented Latin (pinyin tone marks such as `nǐ`) so the base letters survive
        // the filter; without this the echo `nǐ bù shì` collapses to `nbs` and never matches.
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val out = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            if (ch in 'a'..'z' || ch in 'A'..'Z') out.append(ch.lowercaseChar())
        }
        return out.toString()
    }
}
