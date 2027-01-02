/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.NineKeyPrefixChoices
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter

/**
 * PLAN3 #21: the digit run a nine-key keyboard accumulates between composition boundaries.
 *
 * Kept as a pure class so the three lifecycle paths (new input session, detach/detached-from-window,
 * engine composition cleared) can be tested without a View: every path calls [clear] and the
 * buffer, not the view, is the only thing that decides which local candidates may be published.
 *
 * The length cap and "ignore non 2..9 keys" rules are owned by
 * [NineKeyCandidateRules.appendDigit] — this class never grows the run on its own.
 */
internal class NineKeySessionBuffer {

    // The active split is independent of the digit string. A split filters by full reading,
    // while a letter or initials hint filters only by initials.
    var pickedSegmentation: NineKeySegmenter.Segmentation? = null
    var pickedInitials: String? = null
    var pickedReading: String? = null
    var selectedLetter: Char? = null
    var localSyllableOverride: List<String>? = null
    var sideReading: NineKeySideReading? = null

    // Bigram context survives a commit, but never a change of editor.
    var lastCommittedWord: String? = null

    fun resetSelection(prefix: NineKeySideReading? = null) {
        selectedLetter = null
        pickedSegmentation = null
        pickedInitials = null
        sideReading = prefix
        pickedReading = prefix?.syllables?.joinToString("")
        localSyllableOverride = null
    }

    fun appendKeepingPrefix(key: Char) {
        val previous = if (isEmpty) null else sideReading ?: localSyllableOverride?.let { parts ->
            if (parts.isEmpty() || pickedReading != parts.joinToString("")) null
            else NineKeySideReading(digits, parts, parts.lastIndex, parts.last())
        }
        append(key)
        resetSelection(previous?.resized(digits))
    }

    // A filter changes the candidate pool, never the available controls for this run.
    var initialChoices: List<NineKeySideSegmentation> = emptyList()

    var continuation: NineKeyPrefixChoices.Continuation? = null

    var digits: String = ""
        private set(value) {
            initialChoices = emptyList()
            continuation = null
            field = value
        }

    val isEmpty: Boolean get() = digits.isEmpty()

    /** Append one nine-key digit; returns the new run. */
    fun append(key: Char): String {
        digits = NineKeyCandidateRules.appendDigit(digits, key)
        return digits
    }

    /** Drop one digit. Returns `false` when there was nothing to delete. */
    fun backspace(): Boolean {
        if (digits.isEmpty()) return false
        digits = NineKeyCandidateRules.dropLast(digits)
        return true
    }

    /**
     * Mirror the digits the engine still has in composition (see `onPreeditUpdate`). The tail is
     * capped so a pasted/rotated composition can never exceed the native decoder limit.
     */
    fun mirror(text: String): String {
        digits = text.take(NineKeyCandidateRules.MAX_DIGITS)
        return digits
    }

    /**
     * r11 ②：本地预览模式下按音节替换后，直接把 digit 串换成重建结果。
     * 仍然套用同一张 MAX_DIGITS 上限，避免替换后超出会话容量。
     */
    fun replaceDigits(text: String): String = mirror(text)

    /**
     * 截掉尾部 [count] 位 digit（音节级退格 / 改段用）。返回截断后的串。
     *
     * 上限语义与 [append] 相同：只减不增，越界时清空。
     */
    fun truncateTail(count: Int): String {
        if (count <= 0 || digits.isEmpty()) return digits
        digits = if (count >= digits.length) "" else digits.dropLast(count)
        return digits
    }

    /** Drop the run and hand back what was there (callers may keep it for undo). */
    fun clear(): String {
        val previous = digits
        digits = ""
        return previous
    }
}
