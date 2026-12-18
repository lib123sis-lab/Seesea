/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.data.macro

/**
 * One "type the trigger, commit the expansion" pair.
 *
 * [enabled] is a runtime/settings toggle only; the text format has no syntax for it (see
 * [KeyMacros.format]) and it never changes which line owns a trigger while parsing: de-duplication
 * keeps the *first* line with a given trigger, enabled or not.
 */
data class KeyMacro(
    val trigger: String,
    val expansion: String,
    val enabled: Boolean = true,
)

/**
 * Text-level parser/serializer for the macro table. Pure Kotlin: no Android types, no I/O.
 *
 * The table is stored as plain text, one entry per line:
 * ```
 * # a comment line
 * brb 马上回来
 * tmr	明天见
 * ```
 *
 * Rules, applied to a line trimmed of leading/trailing whitespace:
 * - an empty line is ignored;
 * - a line starting with `#` is a comment and ignored;
 * - the trigger is everything before the first space or tab, the expansion is the rest with
 *   leading/trailing whitespace removed;
 * - a trigger may not contain any whitespace or `#` (a `#` would turn the line into a comment, and
 *   a trigger with a space could never be split back out), may not be empty, and is limited to
 *   [MAX_TRIGGER];
 * - an expansion may contain spaces but may not be empty after trimming, may not contain a line
 *   break (the format is line-based), and is limited to [MAX_EXPANSION];
 * - the same trigger appearing again is dropped and counted, keeping the first entry;
 * - only the first [MAX_MACROS] entries that survive validation and de-duplication are kept.
 *
 * Lines that break a rule are skipped, never repaired: truncating or re-splitting a line would
 * silently turn it into a macro that fires on a word the user never chose. The length limits are
 * enforced the same way, by rejecting the line, for the same reason.
 */
object KeyMacros {
    /** Longest accepted trigger, in [String.length] units. */
    const val MAX_TRIGGER = 8

    /** Longest accepted expansion, in [String.length] units. */
    const val MAX_EXPANSION = 200

    /** Most entries kept in one table. */
    const val MAX_MACROS = 50

    /** Full outcome of [parseDetailed]: the kept table plus what was dropped and why. */
    data class ParseResult(
        val macros: List<KeyMacro>,
        /** Non-empty, non-comment lines rejected for breaking a rule. */
        val skippedLines: Int,
        /** Valid lines dropped because an earlier line already took their trigger. */
        val duplicateLines: Int,
        /** Valid, unique lines dropped because [MAX_MACROS] was already reached. */
        val truncatedLines: Int,
    )

    /** Kept macros only; use [parseDetailed] when the dropped-line counters matter. */
    fun parse(raw: String): List<KeyMacro> = parseDetailed(raw).macros

    fun parseDetailed(raw: String): ParseResult {
        val macros = ArrayList<KeyMacro>(minOf(MAX_MACROS, 16))
        val triggers = HashSet<String>(minOf(MAX_MACROS, 16))
        var skipped = 0
        var duplicates = 0
        var truncated = 0
        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            val separator = line.indexOfFirst { it == ' ' || it == '\t' }
            if (separator < 0) {
                // A lone word carries no expansion; treating it as one would invent a macro.
                skipped++
                continue
            }
            val trigger = line.substring(0, separator)
            // Drop the one separating whitespace, keep the rest verbatim, then trim its edges.
            val expansion = line.substring(separator + 1).trim()
            if (!isValidTrigger(trigger) || !isValidExpansion(expansion)) {
                skipped++
                continue
            }
            if (!triggers.add(trigger)) {
                duplicates++
                continue
            }
            if (macros.size >= MAX_MACROS) {
                truncated++
                continue
            }
            macros.add(KeyMacro(trigger, expansion))
        }
        return ParseResult(macros, skipped, duplicates, truncated)
    }

    /**
     * Serializes [macros] back to the text format, one `trigger expansion` line per entry.
     *
     * Output is always readable by [parse]: entries [isSerializable] rejects are omitted, repeated
     * triggers keep their first entry, expansions are trimmed the way the parser trims them, and
     * only the first [MAX_MACROS] entries are written.
     * Therefore `parse(format(x)) == x` for every list [parse] produced, and more generally for any
     * list whose entries are already trimmed, representable and uniquely triggered.
     *
     * `enabled` is not part of the text, so a disabled entry comes back enabled. Callers that must
     * keep the toggle state have to store it alongside the text (see `KeyMacroStore`).
     */
    fun format(macros: List<KeyMacro>): String {
        val triggers = HashSet<String>(minOf(macros.size, MAX_MACROS))
        val lines = ArrayList<String>(minOf(macros.size, MAX_MACROS))
        for (macro in macros) {
            if (!isSerializable(macro)) continue
            if (!triggers.add(macro.trigger)) continue
            if (lines.size >= MAX_MACROS) break
            lines.add(macro.trigger + ' ' + macro.expansion.trim())
        }
        return lines.joinToString("\n")
    }

    /**
     * Exact, case-sensitive lookup (Chinese has no case, so this is plain code-point equality).
     * A disabled macro never fires, so it is not returned.
     */
    fun find(macros: List<KeyMacro>, trigger: String): KeyMacro? =
        macros.firstOrNull { it.enabled && it.trigger == trigger }

    /** Whether [trigger] survives `parse(format(..))` unchanged. */
    fun isValidTrigger(trigger: String): Boolean =
        trigger.isNotEmpty() &&
            trigger.length <= MAX_TRIGGER &&
            trigger.none { it.isWhitespace() || it == '#' }

    /** Whether an already-trimmed [expansion] survives `parse(format(..))` unchanged. */
    fun isValidExpansion(expansion: String): Boolean =
        expansion.isNotEmpty() &&
            expansion.length <= MAX_EXPANSION &&
            expansion.none { it == '\n' || it == '\r' }

    /** Whether [macro] can be written out and read back with the same trigger and expansion. */
    fun isSerializable(macro: KeyMacro): Boolean =
        isValidTrigger(macro.trigger) && isValidExpansion(macro.expansion.trim())
}
