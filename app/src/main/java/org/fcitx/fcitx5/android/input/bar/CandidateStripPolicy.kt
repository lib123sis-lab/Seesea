/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar

import org.fcitx.fcitx5.android.core.candidates.CandidateKind
import org.fcitx.fcitx5.android.data.keycustom.HandleMode

/**
 * Single source of truth for candidate-strip visibility.
 *
 * The strip used to decide visibility in three places (state machine input, `switchUiByState` and
 * `refreshCandidateStrip`), which made "has local candidates but the toolbar is shown" easy to
 * reintroduce. Every caller now asks this object instead of re-deriving the condition.
 *
 * Keyboard-local candidates (nine-key shorthands) are live choices of the same composition even
 * though the engine preedit may be momentarily empty, so they keep the strip alive on their own.
 */
internal object CandidateStripPolicy {
    fun collapseIdle(liftVisible: Boolean, mainKeyboard: Boolean, translating: Boolean,
                     composing: Boolean, local: Boolean, inline: Boolean): Boolean =
        liftVisible && mainKeyboard && !translating && !composing && !local && !inline


    /** True when the strip should be able to show candidates for the current composition. */
    fun showStrip(preeditEmpty: Boolean, engineCandidates: Boolean, localCandidates: Boolean): Boolean =
        localCandidates || (!preeditEmpty && engineCandidates)

    /**
     * The state machine treats the composition as finished only when there is neither engine
     * preedit nor a keyboard-local candidate list to choose from.
     */
    fun effectivePreeditEmpty(preeditEmpty: Boolean, localCandidates: Boolean): Boolean =
        preeditEmpty && !localCandidates

    /**
     * Item 42: the expand arrow exists only when the expanded pager can show something beyond the
     * strip's current page. Keeping this here stops the component and the bar from disagreeing
     * about whether "no candidates" means "hide the arrow".
     */
    fun showExpandButton(total: Int, stripCount: Int): Boolean = total > stripCount

    /**
     * Items 111/112: nine-key local candidates never enter the engine pager, so `engineTotal` is
     * zero even when the expanded window can list several choices. When the keyboard owns the
     * run, expose the arrow as soon as the expanded list has more than one entry; engine-owned
     * (26-key) candidates keep the conservative pager-based rule.
     */
    fun showExpandButtonForRun(
        nineKeyLocalActive: Boolean,
        localExpandedCount: Int,
        engineTotal: Int,
        stripCount: Int,
        wordMode: HandleMode = HandleMode.ENABLED
    ): Boolean = if (nineKeyLocalActive) {
        // Even a single choice needs an accessible route when the strip is not painted.
        localExpandedCount > (if (wordMode == HandleMode.ENABLED) 1 else 0)
    } else {
        showExpandButton(engineTotal, if (wordMode == HandleMode.ENABLED) stripCount else 0)
    }

    /**
     * 一.1: 26-key abbreviations are appended only for a 2–6 letter pinyin preedit, when the cycle
     * is owned by the engine (no nine-key local chips) and the engine did not already fill the
     * strip. Keeping the gate here makes the append decision testable without an IME.
     */
    fun showAbbrevChips(
        preedit: String,
        engineCandidates: Int,
        nineKeyLocalActive: Boolean,
        englishMode: Boolean
    ): Boolean = !nineKeyLocalActive && !englishMode &&
            org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex.shouldQuery(
                preedit,
                engineCandidates
            )

    /**
     * 二.4: spelling chips belong to the 26-key Chinese path only, and only while the engine has
     * no candidate for the preedit (a resolved word wins). Suggestion-only by design.
     */
    fun showSpellChips(
        preedit: String,
        engineCandidates: Int,
        enabled: Boolean,
        englishMode: Boolean,
        nineKeyLocalActive: Boolean
    ): Boolean = enabled && !englishMode && !nineKeyLocalActive &&
            org.fcitx.fcitx5.android.data.correction.SpellChips.isEligible(
                preedit,
                engineCandidates
            )
}

/**
 * 三.1: the kind of a candidate chip. Typed chips get their own separator group and a short prefix
 * so the five suggestion families are visually distinct without rewriting the strip:
 *
 * - [NORMAL]  plain engine/local candidate, group decided by `CandidateGroups.groupOf`;
 * - [ABBREV]  26-key abbreviation (一.1);
 * - [SPELL]   single-character spelling suggestion (二.4);
 * - [CORRECTION] G50 homophone correction: text is `→X`, so it draws no extra prefix;
 * - [FORMAT]  date/time/number formatting chip, prefixed with ƒ;
 * - [CONTACT] contact placeholder, prefixed with 👤;
 * - [EMOJI]   emoji suggestion (icon is the chip itself);
 * - [ENGLISH] T9 English suggestion, grouped with English candidates.
 *
 * Groups 5–10 are new; 3 and 4 reuse `CandidateGroups.ENGLISH` / `CandidateGroups.EMOJI`.
 */
internal enum class CandidateChipType(
    /** Separator group; -1 lets `CandidateGroups.groupOf(text, index)` decide. */
    val group: Int,
    /** Prefix drawn before the chip text; empty for types recognizable on their own. */
    val prefix: String,
) {
    NORMAL(-1, ""),
    ABBREV(5, ""),
    SPELL(6, ""),
    /**
     * G50 上下文纠错：只对「前两名同音」出，文本自带 `→`（见 `ContextCorrection.chipText`），
     * 所以不再加前缀；点击上屏的是箭头后面的词，不改已上屏内容。
     */
    CORRECTION(11, ""),
    FORMAT(7, "ƒ"),
    CONTACT(8, "👤"),
    EMOJI(4, ""),
    ENGLISH(3, ""),
    /** 邮箱地址：候选文本就是完整地址（`zhang@qq.com`），所以不加前缀。 */
    EMAIL(9, ""),
    /**
     * G84 号码补全：候选文本就是纯号码（`13812345678`），不加前缀。单独成组，与 [FORMAT]
     * 的格式化建议用分隔线区分——两者都是数字串下的「工具 chip」，但一个是改写、一个是
     * 通讯录补全，混在一组里读起来像同一类。
     */
    NUMBER(10, ""),
}

/**
 * 三.1 chip rendering helpers. Display-only: the prefix lives in the chip's TextView, never in the
 * candidate arrays, so tapping, pinning and the expanded window keep committing the raw word.
 */
internal object CandidateChipTypes {

    /** Text shown for [text] in a chip of [type]; ordinary candidates are unchanged. */
    fun decorate(text: String, type: CandidateChipType): String =
        if (type.prefix.isEmpty()) text else type.prefix + text
}

/**
 * 三.3B: map a [CandidateKind] hit from the unified source to the chip type shown in the 26-key
 * strip. Engine and nine-key-table hits are already in the strip (or only meaningful on the
 * nine-key keyboard), so they map to `null` and are dropped instead of duplicated.
 */
internal object UnifiedChipMapping {
    fun of(kind: CandidateKind): CandidateChipType? = when (kind) {
        CandidateKind.LEARNING, CandidateKind.CLIPBOARD -> CandidateChipType.NORMAL
        CandidateKind.CONTACT -> CandidateChipType.CONTACT
        CandidateKind.EMOJI -> CandidateChipType.EMOJI
        CandidateKind.ENGINE, CandidateKind.NINEKEY_TABLE, CandidateKind.HORIZONTAL_TABLE -> null
    }
}

/**
 * 二.1: stable context reorder for the 26-key engine candidates.
 *
 * `ContextScorer.scoreAll` returns one bonus per candidate; the reorder must be *stable* so two
 * candidates with the same bonus keep the engine order (a jumpy strip is worse than no context
 * boost). Non-finite scores (NaN/inf from a broken model) are treated as the neutral 1.0 bonus.
 */
internal object CandidateContextOrder {

    private const val NEUTRAL = 0.0

    /** Returns display order as original indices, highest bonus first, ties stable. */
    fun order(factors: DoubleArray): IntArray =
        factors.indices
            .sortedWith(
                compareByDescending<Int> { if (factors[it].isFinite()) factors[it] else NEUTRAL }
                    .thenBy { it }
            )
            .toIntArray()
}

/**
 * 二.7: the 😊 entry chip that opens the existing emoji picker window. It is not an engine or
 * local candidate, so it carries its own negative index outside the auxiliary range.
 */
internal object CandidateEmoji {

    /** Reserved index for the entry chip; never collides with aux chips or the engine. */
    const val ENTRY_INDEX = -99_998

    /**
     * The 😊 entry chip only belongs to the Chinese 26-key strip: nine-key local candidates and
     * English t9 batches keep the strip entirely candidate-driven.
     */
    fun showEntry(englishMode: Boolean, nineKeyLocalActive: Boolean = false,
                  hasCandidates: Boolean = true): Boolean =
        hasCandidates && !englishMode && !nineKeyLocalActive

    /** True when a tapped/held chip index is the 😊 entry (it opens the picker, not a commit). */
    fun isEntry(index: Int): Boolean = index == ENTRY_INDEX

    /** Glyph drawn on the entry chip: the most recently used emoji, or the neutral smiley. */
    fun entryGlyph(recent: List<String>): String =
        recent.firstOrNull { it.isNotBlank() } ?: "\uD83D\uDE0A"
}

/**
 * m02074: the "remaining pinyin" view of a 26-key preedit.
 *
 * The engine may hand back a preedit that contains already committed text in front of the part
 * still being composed ("你好shijie"). Everything the strip asks for by preedit — auxiliary
 * chips, spelling, contacts, the ranking key and the placeholder — must use only the remaining
 * pinyin, otherwise a long composition keeps quoting the whole segment the user already chose.
 */
internal object PreeditRemainder {

    private const val HANZI_START = 0x4E00
    private const val HANZI_END = 0x9FFF

    /**
     * The pinyin typed after the last committed Han character. A preedit without Han characters
     * is returned unchanged; only ASCII pinyin letters (plus the syllable separator) survive, so
     * punctuation or an English word cannot leak into a pinyin query.
     */
    fun afterLastHanzi(text: CharSequence): String {
        val lastHan = text.indexOfLast { it.code in HANZI_START..HANZI_END }
        if (lastHan < 0) return text.toString()
        val tail = StringBuilder(text.length - lastHan)
        for (i in lastHan + 1 until text.length) {
            val c = text[i]
            if (c in 'a'..'z' || c == '\'') tail.append(c)
        }
        return tail.toString()
    }

    /** Removes a known already-committed pinyin prefix when the engine echoes the full string. */
    fun stripCommitted(text: String, committedPrefix: String): String =
        if (committedPrefix.isNotEmpty() && text.startsWith(committedPrefix)) {
            text.removePrefix(committedPrefix)
        } else {
            text
        }
}

/**
 * Tracks the part of a 26-key composition that was already committed.
 *
 * A candidate commit makes the preedit shrink: the new text is a suffix of the old one and the
 * removed head is the pinyin the user has just chosen. That head is remembered, so a later stale
 * frame that echoes the full string is trimmed again to the remaining pinyin. Any unrelated text
 * (new composition, caret jump, English) resets the tracker and leaves the input untouched.
 */
internal class PreeditRemainderTracker {

    private var committedPrefix = ""
    private var served = ""
    private var remaining = ""
    private var pendingAppend = ""

    /** Only a real keystroke can distinguish typing another 'a' from an old 'aaa' echo. */
    fun onTypingKey(key: Char?) {
        pendingAppend = if (key != null && committedPrefix.isNotEmpty()) pendingAppend + key else ""
    }

    /** m02387 B: pinyin consumed by the last partial commit (letters only, may be blank). */
    val committedCode: String
        get() = committedPrefix

    fun reset() {
        committedPrefix = ""
        served = ""
        remaining = ""
        pendingAppend = ""
    }

    /** Returns the remaining pinyin for [raw]; never returns committed text or Han characters. */
    fun update(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) {
            reset()
            return ""
        }
        val afterHanzi = PreeditRemainder.afterLastHanzi(text)
        if (afterHanzi != text) {
            pendingAppend = ""
            committedPrefix = ""
            served = text
            remaining = afterHanzi
            return afterHanzi
        }
        if (served.isNotEmpty() && text.length < served.length && served.endsWith(text)) {
            // Partial commit: the head of the previous preedit has been chosen.
            pendingAppend = ""
            committedPrefix += served.substring(0, served.length - text.length)
            served = text
            remaining = text
            return text
        }
        if (committedPrefix.isNotEmpty()) {
            if (pendingAppend.isNotEmpty() && text.startsWith(remaining) && text.length > remaining.length) {
                val added = text.substring(remaining.length).replace(" ", "")
                if (added.isNotEmpty() && pendingAppend.startsWith(added)) {
                    pendingAppend = pendingAppend.drop(added.length)
                    remaining = text
                    served = text
                    return text
                }
            }
            if (text != remaining && text.startsWith(committedPrefix) &&
                text.startsWith(remaining, committedPrefix.length)) {
                // Stale full-string frame from the engine: drop the committed head again.
                if (text.length != committedPrefix.length + remaining.length) pendingAppend = ""
                remaining = text.removePrefix(committedPrefix)
                served = remaining
                return remaining
            }
            if (remaining.isNotEmpty() && text.startsWith(remaining)) {
                // The engine kept only the remaining pinyin and the user typed more of it.
                if (text != remaining) pendingAppend = ""
                remaining = text
                served = text
                return text
            }
        }
        pendingAppend = ""
        committedPrefix = ""
        served = text
        remaining = text
        return text
    }
}
