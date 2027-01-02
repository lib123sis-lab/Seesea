/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */
package org.fcitx.fcitx5.android.input.preedit

/**
 * How much of a 26-key composition survives a candidate commit.
 *
 * Real-device report: typing `houxuanshuchu` and choosing 候选 left the engine composing the whole
 * string, so the strip and the expanded list kept offering 候选输出/候选数出 — candidates computed
 * from `houxuan` + `shuchu` instead of from `shuchu` alone. The commit itself is correct; what is
 * missing is *seating the remainder back into the host composition* so the session continues from
 * the still-typed pinyin instead of from the whole segment.
 *
 * This object is pure JVM (no Android imports) and answers two questions:
 *
 *  - which pinyin is left after consuming the committed word ({@link plan});
 *  - which `InputConnection` calls that implies ({@link Plan#ops}), so the ordering can be unit
 *    tested with a recording fake instead of a device (`CommitRemainderReseatTest`).
 *
 * libime separates syllables with spaces (`hou xuan shu chu`), but the same preedit also reaches
 * the service as one continuous run (`houxuanshuchu`), so both shapes have to be understood.
 */
internal object CommitRemainderPlanner {
    /** Multiple pauses can commit distinct chunks before libime returns the entire selection.
     * A restarted engine can instead own only the newest chunk. Never infer a prefix from
     * surrounding editor text, where a repeated word may be intentional. */
    internal fun writtenPrefix(previous: String, written: String, panel: String, remainder: String): String {
        if (remainder.isEmpty()) return ""
        val combined = previous + written
        return when {
            previous.isEmpty() || panel.startsWith(combined) -> combined
            panel.startsWith(written) -> written
            else -> combined
        }
    }

    internal fun mergePending(pending: String, incoming: String, fromEngine: Boolean): String =
        if (pending.isEmpty() || (fromEngine && incoming.length > pending.length && incoming.startsWith(pending))) {
            incoming
        } else {
            pending + incoming
        }


    /** The longest pinyin syllable: `zhuang`/`chuang`. */
    private const val MAX_SYLLABLE_LENGTH = 6

    private const val HANZI_START = 0x4E00
    private const val HANZI_END = 0x9FFF

    private val SYLLABLE_DELIMITERS = charArrayOf(' ', '\'', '|', '\t', '\u00b7')

    private val INITIALS = arrayOf(
        "zh", "ch", "sh",
        "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h",
        "j", "q", "x", "r", "z", "c", "s", "y", "w"
    )

    private val FINALS = arrayOf(
        "iang", "iong", "uang", "ueng", "ang", "eng", "ing", "ong", "ian", "iao", "uai", "uan",
        "van", "ai", "ei", "ao", "ou", "an", "en", "er", "ia", "ie", "in", "iu", "ua", "uo",
        "ui", "un", "ue", "ve", "a", "o", "e", "i", "u", "v"
    )

    /** One host call implied by a plan. */
    sealed interface Op {
        /** `InputConnection.setComposingText(text, 1)`. */
        data class SetComposing(val text: String) : Op

        /** Close the host composition (`closeHostComposition` in the service). */
        data object Finish : Op
    }

    /**
     * @param remainder the pinyin still being composed ("" when the commit consumed everything)
     * @param ops host calls to run, in order
     * @param reseat true when the composition must stay open on [remainder]
     * @param reason diagnostic only (`partial`, `consumed`, `unknown`)
     */
    data class Plan(
        val remainder: String,
        val ops: List<Op>,
        val reseat: Boolean,
        val reason: String
    ) {
        companion object {
            fun finish(reason: String) = Plan("", listOf(Op.Finish), false, reason)
        }
    }

    /**
     * Receiver of [Plan.ops].
     *
     * The service supplies an `InputConnection`; `CommitRemainderReseatTest` supplies a recorder,
     * which is how the call order (set the remainder vs finish the composition) is pinned without
     * a device.
     */
    interface ComposingSink {
        fun setComposingText(text: String, cursor: Int)
        fun finishComposingText()
    }

    /** Run [plan] against [sink], in order. */
    fun execute(plan: Plan, sink: ComposingSink) {
        plan.ops.forEach { op ->
            when (op) {
                is Op.SetComposing -> sink.setComposingText(op.text, 1)
                Op.Finish -> sink.finishComposingText()
            }
        }
    }

    /**
     * @param preedit the composition the commit is replacing (`composingText`)
     * @param committed the text that actually reaches the editor (already merged by
     *   `LatinPreeditNormalizer.commitPlan`)
     */
    fun plan(preedit: String, committed: String): Plan {
        if (preedit.isEmpty()) return Plan.finish("no-preedit")
        if (committed.isEmpty()) return Plan.finish("no-commit")
        val consumed = consumedSyllables(committed)
        // Without Han characters nothing tells us how much pinyin the commit ate (English,
        // digits, symbols): keep the existing "close the composition" behaviour.
        if (consumed <= 0) return Plan.finish("unknown")

        // The engine already committed the head of its own preedit ("你好shijie").
        val afterHanzi = afterLastHanzi(preedit)
        if (afterHanzi != preedit) {
            if (afterHanzi.isEmpty()) return Plan.finish("consumed")
            // Residue audit item #8: `候选shuchu` + 输出 used to re-seat the *whole* tail, so the
            // already committed `shu chu` kept producing 候选输出 in the next frame. The commit's
            // Han characters are the syllables it ate from the head of the tail, so drop them.
            val tailSyllables = syllablesOf(afterHanzi) ?: return Plan.finish("unknown")
            if (consumed > tailSyllables.size) {
                // More committed syllables than the tail holds: the payload also contained text
                // that was already Han inside the preedit. Cannot tell what was consumed, so keep
                // the previous behaviour instead of dropping pinyin the user may still want.
                val spaced = hasDelimiter(afterHanzi)
                val kept = if (spaced) tailSyllables.joinToString(" ") else tailSyllables.joinToString("")
                return Plan(kept, listOf(Op.SetComposing(kept)), true, "partial")
            }
            if (consumed == tailSyllables.size) return Plan.finish("consumed")
            val rest = tailSyllables.drop(consumed)
            val spaced = hasDelimiter(afterHanzi)
            val remainder = if (spaced) rest.joinToString(" ") else rest.joinToString("")
            return if (remainder.isEmpty()) {
                Plan.finish("consumed")
            } else {
                Plan(remainder, listOf(Op.SetComposing(remainder)), true, "partial")
            }
        }

        val spaced = hasDelimiter(preedit)
        val syllables = syllablesOf(preedit) ?: return Plan.finish("unknown")
        if (syllables.size <= consumed) return Plan.finish("consumed")
        val rest = syllables.drop(consumed)
        val remainder = if (spaced) rest.joinToString(" ") else rest.joinToString("")
        if (remainder.isEmpty()) return Plan.finish("consumed")
        return Plan(remainder, listOf(Op.SetComposing(remainder)), true, "partial")
    }

    /**
     * How many pinyin syllables the committed text consumed. A Han character is one syllable, so
     * 候选 consumed two (`hou`, `xuan`) and 输出 two more. Anything without Han characters
     * returns 0, which callers treat as "cannot tell".
     */
    fun consumedSyllables(committed: String): Int {
        var count = 0
        var index = 0
        while (index < committed.length) {
            val code = committed.codePointAt(index)
            if (code in HANZI_START..HANZI_END) count++
            index += Character.charCount(code)
        }
        return count
    }

    /** Strip only a prefix which this editor already received from a partial selection. */
    fun panelSpelling(panel: String, writtenPrefix: String): String? {
        val tail = panel.removePrefix(writtenPrefix)
        if (tail.any { it !in 'a'..'z' && it !in SYLLABLE_DELIMITERS }) return null
        return tail.filter { it in 'a'..'z' }.ifEmpty { null }
    }

    /** Return the unsegmented spelling only if new keystrokes account for every added letter. */
    fun appendedPanelSpelling(current: String, panel: String, dispatchedKeys: Long): String? {
        if (current.isEmpty() || current.any { it !in 'a'..'z' } || dispatchedKeys <= 0) return null
        if (panel.any { it !in 'a'..'z' && it !in SYLLABLE_DELIMITERS }) return null
        val next = panel.filter { it in 'a'..'z' }
        val added = next.length - current.length
        return next.takeIf { added.toLong() in 1..dispatchedKeys && it.startsWith(current) }
    }

    /** The pinyin typed after the last Han character, or [text] itself when there is none. */
    fun afterLastHanzi(text: String): String {
        val lastHan = text.indexOfLast { it.code in HANZI_START..HANZI_END }
        if (lastHan < 0) return text
        val tail = StringBuilder(text.length - lastHan)
        for (i in lastHan + 1 until text.length) {
            val c = text[i]
            if (c in 'a'..'z' || c == '\'') tail.append(c)
        }
        return tail.toString()
    }

    fun hasDelimiter(text: String): Boolean = text.any { it in SYLLABLE_DELIMITERS }

    /**
     * The syllables of [text], or null when this is not a pinyin run. Delimited text is split as
     * is; a continuous run is segmented greedily with backtracking so `houxuanshuchu` becomes
     * `hou xuan shu chu` rather than an arbitrary cut.
     */
    fun syllablesOf(text: String): List<String>? {
        if (text.isEmpty()) return null
        if (hasDelimiter(text)) {
            val parts = text.split(*SYLLABLE_DELIMITERS)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (parts.isEmpty()) return null
            if (parts.any { !isAsciiLetters(it) }) return null
            return parts
        }
        if (!isAsciiLetters(text)) return null
        // Keep the longest viable syllable, without revisiting the same failed
        // suffix exponentially often or growing the stack on long compositions.
        val next = IntArray(text.length + 1)
        next[text.length] = text.length
        for (start in text.lastIndex downTo 0) {
            for (end in minOf(text.length, start + MAX_SYLLABLE_LENGTH) downTo start + 1) {
                if (next[end] != 0 && isSyllable(text.substring(start, end))) {
                    next[start] = end
                    break
                }
            }
        }
        if (next[0] == 0) return null
        return buildList {
            var i = 0
            while (i < text.length) {
                add(text.substring(i, next[i]))
                i = next[i]
            }
        }
    }

    private fun isSyllable(text: String): Boolean {
        for (initial in INITIALS) {
            if (!text.startsWith(initial)) continue
            val suffix = text.substring(initial.length)
            if (suffix in FINALS) return true
        }
        return text in FINALS
    }

    private fun isAsciiLetters(text: CharSequence): Boolean =
        text.all { it in 'a'..'z' || it in 'A'..'Z' }
}
